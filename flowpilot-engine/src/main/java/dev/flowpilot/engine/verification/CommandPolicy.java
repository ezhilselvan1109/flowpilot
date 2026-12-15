package dev.flowpilot.engine.verification;

import dev.flowpilot.domain.exception.SecurityPolicyException;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Validates verification shell commands against allowlist prefixes, denylist patterns, and
 * shell-metacharacter injection guards (DOC-206, ADR-010, TASK-072).
 */
public class CommandPolicy {

    private static final List<String> DEFAULT_ALLOWLIST = List.of(
            "mvn",
            "java",
            "python",
            "git status",
            "git diff"
    );

    private static final List<String> DEFAULT_DENYLIST = List.of(
            "rm -rf /",
            "git push --force",
            "format ",
            "curl * | sh"
    );

    private static final Pattern SHELL_METACHAR_PATTERN = Pattern.compile("[|;&`<>\\r\\n]|\\$\\(");

    private final List<String> allowlistPrefixes;
    private final List<Pattern> denylistRegexes;
    private final List<String> rawDenylistPatterns;

    public CommandPolicy(List<String> allowlistPrefixes, List<String> denylistPatterns) {
        Objects.requireNonNull(allowlistPrefixes, "allowlistPrefixes must not be null");
        Objects.requireNonNull(denylistPatterns, "denylistPatterns must not be null");

        List<String> cleanedAllow = new ArrayList<>(allowlistPrefixes.size());
        for (String prefix : allowlistPrefixes) {
            if (prefix != null && !prefix.isBlank()) {
                cleanedAllow.add(collapseWhitespace(prefix.trim()));
            }
        }
        this.allowlistPrefixes = List.copyOf(cleanedAllow);

        List<String> cleanedDeny = new ArrayList<>(denylistPatterns.size());
        List<Pattern> compiledDeny = new ArrayList<>(denylistPatterns.size());
        for (String pattern : denylistPatterns) {
            if (pattern != null && !pattern.isBlank()) {
                String trimmed = pattern.trim();
                cleanedDeny.add(trimmed);
                compiledDeny.add(compileWildcardPattern(trimmed));
            }
        }
        this.rawDenylistPatterns = List.copyOf(cleanedDeny);
        this.denylistRegexes = List.copyOf(compiledDeny);
    }

    public static CommandPolicy defaults() {
        return new CommandPolicy(DEFAULT_ALLOWLIST, DEFAULT_DENYLIST);
    }

    public static CommandPolicy fromProjectConfig(ProjectConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        ProjectConfig.VerificationConfig ver = config.verification();
        return new CommandPolicy(ver.commandAllowlistPrefixes(), ver.commandDenylistPatterns());
    }

    /**
     * Parses and validates {@code rawCommand} strictly against denylist patterns, shell injection
     * rules, and allowlist prefixes, returning argument tokens ready for {@link ProcessBuilder}.
     *
     * @throws SecurityPolicyException if rejected by denylist, injection guard, or allowlist policy
     */
    public List<String> validateAndTokenize(String rawCommand) {
        if (rawCommand == null || rawCommand.isBlank()) {
            throw new SecurityPolicyException("SECURITY_VIOLATION: Verification command must not be blank");
        }
        String trimmed = rawCommand.trim();
        if (trimmed.indexOf('\0') >= 0) {
            throw new SecurityPolicyException("SECURITY_VIOLATION: Command contains forbidden NUL byte");
        }

        // Always evaluate denylist BEFORE allowlist and tokenization.
        String normalizedForDeny = collapseWhitespace(trimmed).toLowerCase(Locale.ROOT) + " ";
        for (int i = 0; i < denylistRegexes.size(); i++) {
            if (denylistRegexes.get(i).matcher(normalizedForDeny).find()
                    || denylistRegexes.get(i).matcher(trimmed.toLowerCase(Locale.ROOT)).find()) {
                throw new SecurityPolicyException(
                        "SECURITY_VIOLATION: Command rejected by denylist pattern '"
                                + rawDenylistPatterns.get(i) + "'");
            }
        }

        List<String> tokens = tokenizeSafely(trimmed);
        if (tokens.isEmpty()) {
            throw new SecurityPolicyException("SECURITY_VIOLATION: Command tokenized to zero arguments");
        }

        if (!matchesAllowlist(tokens)) {
            throw new SecurityPolicyException(
                    "SECURITY_VIOLATION: Command executable/prefix '" + tokens.getFirst()
                            + "' is not permitted by verification allowlist " + allowlistPrefixes);
        }
        return tokens;
    }

    private boolean matchesAllowlist(List<String> tokens) {
        for (String allowed : allowlistPrefixes) {
            List<String> prefixTokens = List.of(allowed.split("\\s+"));
            if (tokens.size() < prefixTokens.size()) {
                continue;
            }
            boolean match = true;
            for (int i = 0; i < prefixTokens.size(); i++) {
                String actual = i == 0 ? executableNameOnly(tokens.get(0)) : tokens.get(i);
                if (!actual.equals(prefixTokens.get(i))) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return true;
            }
        }
        return false;
    }

    private static String executableNameOnly(String token) {
        int slash = Math.max(token.lastIndexOf('/'), token.lastIndexOf('\\'));
        String base = slash >= 0 ? token.substring(slash + 1) : token;
        String lower = base.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".exe") || lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            return base.substring(0, base.length() - 4);
        }
        return base;
    }

    static List<String> tokenizeSafely(String command) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        boolean hasTokenContent = false;

        for (int i = 0; i < command.length(); i++) {
            char ch = command.charAt(i);
            if (!inSingle && !inDouble) {
                if (ch == '$') {
                    if (i + 1 < command.length() && command.charAt(i + 1) == '(') {
                        throw new SecurityPolicyException(
                                "SECURITY_VIOLATION: Command substitution '$(' is forbidden");
                    }
                }
                if (SHELL_METACHAR_PATTERN.matcher(String.valueOf(ch)).matches()) {
                    throw new SecurityPolicyException(
                            "SECURITY_VIOLATION: Forbidden shell metacharacter '" + ch + "' in command");
                }
                if (Character.isWhitespace(ch)) {
                    if (hasTokenContent) {
                        tokens.add(current.toString());
                        current.setLength(0);
                        hasTokenContent = false;
                    }
                    continue;
                }
                if (ch == '\'') {
                    inSingle = true;
                    hasTokenContent = true;
                    continue;
                }
                if (ch == '"') {
                    inDouble = true;
                    hasTokenContent = true;
                    continue;
                }
                current.append(ch);
                hasTokenContent = true;
            } else if (inSingle) {
                if (ch == '\'') {
                    inSingle = false;
                } else {
                    current.append(ch);
                }
            } else {
                if (ch == '"') {
                    inDouble = false;
                } else if (ch == '\\' && i + 1 < command.length()) {
                    char next = command.charAt(i + 1);
                    if (next == '"' || next == '\\') {
                        current.append(next);
                        i++;
                    } else {
                        current.append(ch);
                    }
                } else {
                    current.append(ch);
                }
            }
        }

        if (inSingle || inDouble) {
            throw new SecurityPolicyException("SECURITY_VIOLATION: Unterminated quote in verification command");
        }
        if (hasTokenContent) {
            tokens.add(current.toString());
        }
        return List.copyOf(tokens);
    }

    private static Pattern compileWildcardPattern(String rawPattern) {
        String lower = collapseWhitespace(rawPattern).toLowerCase(Locale.ROOT);
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (ch == '*') {
                regex.append(".*");
            } else {
                regex.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE);
    }

    private static String collapseWhitespace(String input) {
        return input.replaceAll("\\s+", " ").trim();
    }
}
