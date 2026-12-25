#!/usr/bin/env python3
"""Compile against an installed JetBrains IDE and create an installable ZIP.
No network access, Gradle, or SDK download needed. Requires a full JDK.
"""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile
import xml.etree.ElementTree as ET

PROJECT = Path(__file__).resolve().parents[1]

def die(message):
    raise SystemExit(message)

def ide_home(path):
    root = Path(path).expanduser().resolve()
    if (root / "Contents" / "lib").is_dir():
        root = root / "Contents"
    if not (root / "lib").is_dir() or not (root / "plugins").is_dir():
        die(f"IDE not found at {root}. Pass --ide with the path to the IDE application/directory.")
    return root

def build_number(home):
    for path in (home / "product-info.json", home / "Resources" / "product-info.json"):
        if path.is_file():
            value = json.loads(path.read_text(encoding="utf-8")).get("buildNumber", "")
            match = re.search(r"(?:^[A-Z]+-)?(\d{3})\.", value)
            if match:
                return match.group(1), value
    for path in (home / "build.txt", home / "Resources" / "build.txt"):
        if path.is_file():
            value = path.read_text().strip()
            match = re.search(r"(?:^[A-Z]+-)?(\d{3})\.", value)
            if match:
                return match.group(1), value
    die("Could not read IDE build number from product-info.json/build.txt.")

def javac_for(args, home, required):
    executable = "javac.exe" if os.name == "nt" else "javac"
    if args.jdk:
        root = Path(args.jdk).expanduser()
        candidates = [root / "bin" / executable, root / "Contents" / "Home" / "bin" / executable]
    else:
        candidates = [home / "jbr" / "Contents" / "Home" / "bin" / executable,
                      home / "jbr" / "bin" / executable]
        if os.environ.get("JAVA_HOME"):
            candidates.insert(0, Path(os.environ["JAVA_HOME"]) / "bin" / executable)
        if shutil.which(executable):
            candidates.append(Path(shutil.which(executable)))
    for candidate in candidates:
        if not candidate.is_file():
            continue
        try:
            result = subprocess.run([str(candidate), "-version"], capture_output=True, text=True, timeout=15)
            match = re.search(r"javac\s+(\d+)", result.stdout + result.stderr)
            if result.returncode == 0 and match and int(match.group(1)) >= required:
                return candidate.resolve()
        except (OSError, subprocess.TimeoutExpired):
            pass
    die(f"A full JDK {required} or newer is required. Set JAVA_HOME or pass --jdk /path/to/jdk.")

def jar_files(directory):
    return sorted(p for p in directory.rglob("*.jar") if p.is_file())

def classpath(home):
    jars = jar_files(home / "lib")
    # Git4Idea and (2026.3+) the separately bundled VCS platform plugin.
    candidates = [d for d in (home / "plugins").iterdir() if d.is_dir()]
    relevant = [d for d in candidates if "git4idea" in d.name.lower() or
                d.name.lower() in {"git", "vcs", "vcs-log", "vcs-git", "platform-vcs", "platform-vcs-plugin", "com.intellij.platform.vcs"}]
    for directory in relevant:
        jars.extend(jar_files(directory / "lib"))
    # Distribution layouts can change; find plugin jars containing the actual APIs.
    required = {"com/intellij/vcs/log/ui/table/column/VcsLogCustomColumn.class",
                "com/intellij/vcs/log/ui/table/GraphTableModel.class",
                "git4idea/commands/Git.class", "com/intellij/openapi/vcs/ProjectLevelVcsManager.class"}
    def missing(paths, wanted):
        wanted = set(wanted)
        for path in paths:
            if not wanted:
                break
            try:
                with zipfile.ZipFile(path) as archive:
                    wanted.difference_update(name for name in wanted.copy() if name in archive.NameToInfo)
            except zipfile.BadZipFile:
                continue
        return wanted
    absent = missing(jars, required)
    if absent:
        for directory in candidates:
            if directory in relevant:
                continue
            extra = jar_files(directory / "lib")
            remaining = missing(extra, absent)
            if remaining != absent:
                jars.extend(extra)
                absent = remaining
                if not absent:
                    break
    if absent:
        die("Required IDE APIs not found: " + ", ".join(sorted(absent)))
    return list(dict.fromkeys(jars))

def quote_arg(value):
    return '"' + str(value).replace('\\', '\\\\').replace('"', '\\"') + '"'

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ide", default="/Applications/WebStorm.app")
    parser.add_argument("--jdk", help="JDK home (otherwise JAVA_HOME, bundled JBR or PATH is used)")
    args = parser.parse_args()
    home = ide_home(args.ide)
    branch, number = build_number(home)
    if not 253 <= int(branch) <= 263:
        die(f"IDE build {number} is outside the intended 253–263 platform range.")
    javac = javac_for(args, home, 25 if int(branch) >= 262 else 21)
    jars = classpath(home)
    print(f"Building for {number} with {javac}", flush=True)
    resources = PROJECT / "src" / "main" / "resources"
    version = ET.parse(resources / "META-INF" / "plugin.xml").findtext("version", "")
    if not re.fullmatch(r"[0-9]+[.][0-9]+[.][0-9]+", version):
        die("Expected a numeric major.minor.patch version in plugin.xml.")
    output = PROJECT / "build" / "distributions" / f"git-line-stats-{version}-{branch}.zip"
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="git-line-stats-build-") as temp_dir:
        temp = Path(temp_dir)
        classes = temp / "classes"
        classes.mkdir()
        sources = sorted((PROJECT / "src" / "main" / "java").rglob("*.java"))
        argv = ["--release", "21", "-encoding", "UTF-8", "-proc:none", "-classpath",
                os.pathsep.join(map(str, jars)), "-d", str(classes), *map(str, sources)]
        argfile = temp / "javac.args"
        argfile.write_text("\n".join(map(quote_arg, argv)), encoding="utf-8")
        # Do not publish a plugin if compilation against the actual installed SDK fails.
        subprocess.run([str(javac), "@" + str(argfile)], check=True)
        shutil.copytree(resources, classes, dirs_exist_ok=True)
        descriptor = classes / "META-INF" / "plugin.xml"
        text = descriptor.read_text(encoding="utf-8")
        text = re.sub(r'<idea-version since-build="[^"]+" until-build="[^"]+"\s*/>',
                      f'<idea-version since-build="{branch}" until-build="{branch}.*"/>', text)
        ET.fromstring(text)
        descriptor.write_text(text, encoding="utf-8")
        jar = temp / "git-line-stats.jar"
        with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as archive:
            for path in sorted(classes.rglob("*")):
                if path.is_file():
                    archive.write(path, path.relative_to(classes).as_posix())
        with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
            archive.write(jar, "git-line-stats/lib/git-line-stats.jar")
    print(f"Installable plugin: {output}")

if __name__ == "__main__":
    main()
