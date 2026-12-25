package io.github.gitlinestats;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Git command and parser, independent of IntelliJ APIs. */
public final class GitStats {
    private static final String MARKER = "@@git-line-stats:";
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{40}|[0-9a-f]{64}");
    private GitStats() {}

    public record Counts(long added, long deleted, long binaries) {
        static final Counts ZERO = new Counts(0, 0, 0);

        Counts plus(long insertions, long deletions, long binaryFiles) {
            return new Counts(Math.addExact(added, insertions), Math.addExact(deleted, deletions),
                    Math.addExact(binaries, binaryFiles));
        }

        // Without -z Git quotes control characters in paths. Only the two counts matter.
        Counts addNumstat(String line) {
            int a = line.indexOf('\t');
            int b = a < 0 ? -1 : line.indexOf('\t', a + 1);
            if (b < 0) return this;
            String left = line.substring(0, a), right = line.substring(a + 1, b);
            if (left.equals("-") && right.equals("-")) return plus(0, 0, 1);
            if (!digits(left) || !digits(right)) return this;
            return plus(Long.parseLong(left), Long.parseLong(right), 0);
        }
    }

    static List<String> diffArguments(boolean fresh) {
        return List.of("--numstat", "--find-renames", "--no-ext-diff", "--no-textconv",
                "--no-color", "--no-relative", "--ignore-submodules=none", fresh ? "--cached" : "HEAD", "--");
    }

    public static boolean isHash(String hash) {
        return hash != null && HASH.matcher(hash).matches();
    }

    /** Parameters for git log; no shell interpolation, no filenames supplied by the UI. */
    public static List<String> arguments(Collection<String> hashes) {
        if (hashes.isEmpty()) throw new IllegalArgumentException("No commits requested");
        List<String> args = new ArrayList<>(List.of(
                "--no-walk=unsorted", "--format=" + MARKER + "%H",
                "--numstat", "--root", "--diff-merges=first-parent", "--find-renames",
                "--no-ext-diff", "--no-textconv", "--no-color", "--no-notes",
                "--no-show-signature", "--no-decorate", "--no-relative", "--ignore-submodules=none"));
        for (String hash : hashes) {
            if (!isHash(hash)) throw new IllegalArgumentException("Invalid commit hash");
            args.add(hash);
        }
        args.add("--");
        return args;
    }

    public static Map<String, Counts> parse(Iterable<String> lines, Collection<String> requested) {
        Map<String, Counts> result = new LinkedHashMap<>();
        var expected = java.util.Set.copyOf(requested);
        String current = null;
        Counts total = Counts.ZERO;
        for (String line : lines) {
            if (line.startsWith(MARKER)) {
                if (current != null) result.put(current, total);
                String hash = line.substring(MARKER.length());
                current = expected.contains(hash) && isHash(hash) ? hash : null;
                total = Counts.ZERO;
            } else if (current != null) {
                total = total.addNumstat(line);
            }
        }
        if (current != null) result.put(current, total);
        return result;
    }

    private static boolean digits(String s) {
        return !s.isEmpty() && s.chars().allMatch(c -> c >= '0' && c <= '9');
    }
}
