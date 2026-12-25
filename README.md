# Git Line Stats

See how many lines changed before you commit and while browsing Git history. Git Line Stats adds totals to the **Commit** tool window and two columns to the **Git Log** in WebStorm.

[Download a release](https://github.com/anonimizerme/git-line-stats/releases) · [Latest builds](https://github.com/anonimizerme/git-line-stats/actions/workflows/build.yml?query=branch%3Amain) · [Install](#install)

## Commit

Open **Commit** and look at the changelist header. Here, five files contain **128 additions** and **18 deletions**. The total covers the entire changelist, including unchecked files. Each changelist gets its own total.

<img src="docs/commit.png" width="450" alt="Changes header showing 5 files, +128 lines and −18 lines above a list of search feature files">

## Git Log

Open **Git → Log**. The **Lines added (+)** and **Lines deleted (-)** columns show the size of each commit. Drag the columns to reposition them. If either column is hidden, open **Presentation Settings → Show Columns** and enable it.

![Git Log with six example commits. Highlight matching text added 24 lines and deleted 6. Remove duplicate requests added 5 lines and deleted 19.](docs/git-log.png)

_Both examples use a fictional project and sample commits. The appearance depends on your IDE theme._

## Install

The packaged plugin targets **WebStorm 2026.3.x** (build **263**). Enable the bundled Git plugin and configure Git 2.31 or newer in **Settings → Version Control → Git**.

1. Open [Releases](https://github.com/anonimizerme/git-line-stats/releases) and download the asset named `git-line-stats-<version>-263.zip`. Leave it zipped. The **Source code** archives contain the project files.
2. In WebStorm, open **Settings → Plugins**, click the gear icon and choose [Install Plugin from Disk…](https://www.jetbrains.com/help/webstorm/managing-plugins.html).
3. Select the downloaded ZIP and restart WebStorm if prompted. Open a Git project to see the counts.

To try a build before release, sign in to GitHub, open a successful [main workflow run](https://github.com/anonimizerme/git-line-stats/actions/workflows/build.yml?query=branch%3Amain) and download the plugin ZIP under **Artifacts**. Follow steps 2 and 3 to install or update it.

## How to read the counts

- **Local changes** compare saved files with `HEAD`. Staged and unstaged edits count together. Before the first commit, the plugin counts staged changes. Unversioned files appear in the total once you add them to Git.
- **Split files** use the line ranges assigned by WebStorm when available. Without those ranges, Git counts the whole file.
- **History** compares a commit with its first parent, including merges. A root commit is compared with an empty tree.
- **Binary content** contributes no lines. A rename without edits contributes `+0 −0`.

The plugin runs Git in the background. Save your edits and refresh **Commit** to recalculate local totals. If the changelist header is hidden, there is nowhere to display the total. In **Git Log**, `…` means the counts are loading and `—` means Git could not provide them.

## Build from source

Use Python 3, JDK 25, Git and a local WebStorm installation. The same script builds the release ZIP in CI. On macOS, for example, run the following from the repository root.

```sh
bash scripts/test-core.sh
python3 scripts/build-local.py --ide /Applications/WebStorm.app
```

Replace the path with your installation directory. For a Toolbox installation on macOS, try `~/Applications/WebStorm.app`. Use `--jdk /path/to/jdk` to select a compiler. The installable ZIP is in `build/distributions/`.

## Release

[GitHub Actions](.github/workflows/build.yml) tests and packages every pull request and push to `main`. To publish a release, update `<version>` in [plugin.xml](src/main/resources/META-INF/plugin.xml), commit the change and push a matching tag from the tested commit.

```sh
git tag v0.2.0
git push origin v0.2.0
```

Replace `0.2.0` with the version being released. A mismatched tag fails the build. Only a matching tag publishes a GitHub release with the tested plugin ZIP attached.
