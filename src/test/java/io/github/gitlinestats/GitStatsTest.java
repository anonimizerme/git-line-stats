package io.github.gitlinestats;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** No JUnit/IDE required: run with scripts/test-core.sh. */
public final class GitStatsTest {
    private static Path repo;
    private static int assertions;
    public static void main(String[] args) throws Exception {
        unit();
        repo = Files.createTempDirectory("git-line-stats-test-");
        try { integration(); }
        finally {
            try (var files = Files.walk(repo)) {
                for (Path p : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
        System.out.println("PASS: " + assertions + " checks, including real Git history");
    }

    private static void unit() {
        String a = "a".repeat(40), b = "b".repeat(64), c = "c".repeat(40);
        var result = GitStats.parse(List.of("@@git-line-stats:" + a, "", "3\t8\tfile.js", "-\t-\timg.png",
                "2\t0\t\"odd\\tname\"", "@@git-line-stats:" + b, "", "@@git-line-stats:" + c, "9\t1\tignored"), List.of(a,b));
        eq(result.get(a), new GitStats.Counts(5,8,1));
        eq(result.get(b), new GitStats.Counts(0,0,0));
        eq(result.containsKey(c), false);
        eq(GitStats.isHash(b), true);
        eq(GitStats.isHash("--all"), false);
        try { GitStats.arguments(List.of("--all")); throw new AssertionError("unsafe revision accepted"); }
        catch (IllegalArgumentException expected) { assertions++; }
    }

    private static void integration() throws Exception {
        git("init", "-b", "main");
        git("config", "user.name", "Test User");
        git("config", "user.email", "test@example.invalid");
        git("config", "commit.gpgsign", "false");
        git("config", "core.autocrlf", "false");
        git("config", "core.quotepath", "false");
        git("config", "diff.renames", "false");
        write("story.txt", "one\ntwo\nthree\n");
        git("add", "story.txt");
        eq(diff(true, "story.txt"), new GitStats.Counts(3,0,0));
        String root = commit("root");
        write("story.txt", "one\nTHREE\nfour\nfive\n");
        String edit = commit("edit");
        Files.write(repo.resolve("data.bin"), new byte[]{0, 1, 2, 0, 9});
        String binary = commit("binary");
        git("mv", "story.txt", "renamed.txt");
        String rename = commit("rename");
        git("commit", "--allow-empty", "-m", "empty");
        String empty = head();
        write("name\twith\nnewline.txt", "odd\n");
        String odd = commit("unusual filename");
        git("checkout", "-b", "feature");
        write("feature.txt", "a\nb\n");
        String feature = commit("feature");
        git("checkout", "main");
        write("main.txt", "main\n");
        String main = commit("main");
        git("merge", "--no-ff", "feature", "-m", "merge");
        String merge = head();
        Files.delete(repo.resolve("feature.txt"));
        String deletion = commit("delete file");
        // Force config that would otherwise contaminate pretty output.
        git("config", "log.decorate", "full");
        git("config", "color.ui", "always");
        git("config", "log.diffMerges", "separate");
        var hashes = List.of(merge, empty, root, binary, odd, rename, feature, main, edit, deletion);
        var command = new ArrayList<>(List.of("log"));
        command.addAll(GitStats.arguments(hashes));
        var result = GitStats.parse(git(command.toArray(String[]::new)).lines().toList(), hashes);
        eq(result.size(), hashes.size());
        eq(result.get(root), new GitStats.Counts(3,0,0));
        eq(result.get(edit), new GitStats.Counts(3,2,0));
        eq(result.get(binary), new GitStats.Counts(0,0,1));
        eq(result.get(rename), new GitStats.Counts(0,0,0));
        eq(result.get(empty), new GitStats.Counts(0,0,0));
        eq(result.get(odd), new GitStats.Counts(1,0,0));
        eq(result.get(feature), new GitStats.Counts(2,0,0));
        eq(result.get(main), new GitStats.Counts(1,0,0));
        eq(result.get(merge), new GitStats.Counts(2,0,0));
        eq(result.get(deletion), new GitStats.Counts(0,2,0));

        git("mv", "renamed.txt", "новое имя.txt");
        eq(diff(false, "renamed.txt", "новое имя.txt"), GitStats.Counts.ZERO);
        write("main.txt", "staged\n");
        git("add", "main.txt");
        write("main.txt", "working\nextra\n");
        write("added.txt", "a\nb\nc\n");
        git("add", "added.txt");
        Files.delete(repo.resolve("name\twith\nnewline.txt"));
        Files.write(repo.resolve("data.bin"), new byte[]{0, 3});
        write("untracked.txt", "not in Changes\n");
        eq(diff(false, "main.txt"), new GitStats.Counts(2,1,0));
        eq(diff(false, "added.txt", "data.bin", "name\twith\nnewline.txt"), new GitStats.Counts(3,1,1));
        eq(diff(false, "."), new GitStats.Counts(5,2,1));
        write("main.txt", "main\n");
        eq(diff(false, "main.txt"), GitStats.Counts.ZERO);
    }

    private static GitStats.Counts diff(boolean fresh, String... paths) throws Exception {
        var command = new ArrayList<>(List.of("diff"));
        command.addAll(GitStats.diffArguments(fresh));
        command.addAll(List.of(paths));
        var total = GitStats.Counts.ZERO;
        for (String line : git(command.toArray(String[]::new)).lines().toList()) total = total.addNumstat(line);
        return total;
    }

    private static void write(String name, String content) throws IOException {
        Files.writeString(repo.resolve(name), content, StandardCharsets.UTF_8);
    }
    private static String commit(String message) throws Exception {
        git("add", "-A"); git("commit", "-m", message); return head();
    }
    private static String head() throws Exception { return git("rev-parse", "HEAD").trim(); }
    private static String git(String... args) throws Exception {
        var cmd = new ArrayList<>(List.of("git")); cmd.addAll(List.of(args));
        var builder = new ProcessBuilder(cmd).directory(repo.toFile());
        builder.environment().put("GIT_CONFIG_NOSYSTEM", "1");
        builder.environment().put("GIT_CONFIG_GLOBAL", "/dev/null");
        // Git emits progress/diagnostics on stderr; parser tests consume stdout only.
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process p = builder.start();
        String stdout = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0) throw new AssertionError(cmd + " failed: " + stdout);
        return stdout;
    }
    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError("Expected " + expected + ", got " + actual);
        assertions++;
    }
}
