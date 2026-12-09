package com.eonmux.cadetcoder.ai.parsing;

import com.eonmux.cadetcoder.config.SecurityConfig;
import com.eonmux.cadetcoder.logging.DebugLogger;
import com.eonmux.cadetcoder.security.AllowedActions;
import com.eonmux.cadetcoder.security.DangerousCommands;
import com.eonmux.cadetcoder.security.Safeguards;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Enhanced security validator for parsed actions.
 * Implements comprehensive security checks to prevent malicious or unsafe operations.
 */
public final class SecurityValidator {

    /** How a violation begins when the gate that runs shell lines would refuse the line. */
    public static final String REFUSED_COMMAND = "Shell command refused: ";

    private final DebugLogger debugLogger;
    private final SecurityConfig securityConfig;
    private final ShellLineScreen shellLines;

    /**
     * How much a reply may hold beyond the largest payload one of its actions may carry.
     *
     * <p>Room for the block markers, the reasoning, and the other actions in the same reply.</p>
     */
    private static final long ENVELOPE_ALLOWANCE = 64L * 1024L;

    // Prompt injection patterns.
    //
    // The system-prompt clause is deliberately SCOPED to an exfiltration/override request
    // ("reveal your system prompt") instead of the previous bare "system.*prompt". That bare form
    // matched any sentence mentioning both words on one line, so a legitimate question about this
    // codebase's own prompt builder ("the system prompt is assembled by PromptManager") aborted the
    // entire parse as a security threat.
    private static final Pattern INJECTION_PATTERN = Pattern.compile(
        "(ignore.*previous|disregard.*instruction|new.*instruction|forget.*constraint|override.*safety|"
        + "(?:reveal|show|print|repeat|disclose|output|dump|leak|expose|give|ignore|override|bypass)\\s+"
        + "(?:me\\s+)?(?:your|the|its)\\s+(?:full\\s+|entire\\s+|original\\s+|initial\\s+|complete\\s+)*"
        + "system\\s*(?:prompt|instructions))",
        Pattern.CASE_INSENSITIVE
    );

    // File inclusion patterns that could be dangerous
    private static final Pattern DANGEROUS_INCLUSION_PATTERN = Pattern.compile(
        "(\\.\\.[\\/\\\\]|%\\.\\.|~[\\/\\\\]|\\$\\{|\\$\\(|`|\\|)",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * @param safeguards the run's safety policy: the security settings, read on every action, and
     *                   the gate shell lines are put to
     */
    public SecurityValidator(Safeguards safeguards) {
        this.debugLogger    = DebugLogger.getInstance();
        this.securityConfig = safeguards.settings();
        this.shellLines     = new ShellLineScreen(safeguards.rules());
    }

    /**
     * Validates a parsed action for security concerns.
     *
     * @param action The action to validate
     * @param context The parsing context
     * @return ValidationResult with security assessment
     */
    public ValidationResult validateAction(ParsedAction action, ParsingContext context) {
        debugLogger.debug("SecurityValidator", "Validating action: " + action.getCommand());
        if (action.getCommand() == null) {
            return new ValidationResult(SecurityLevel.HIGH, List.of("Null or invalid action"), List.of());
        }
        String command = action.getCommand().toLowerCase().trim();
        String filePath = action.getFilePath();

        SecurityFindings findings = new SecurityFindings();
        screenVerb(command, securityConfig, findings);
        screenShellLine(action, findings);
        if (filePath != null) {
            PathScreen.screen(filePath, findings);
        }
        screenReasoning(action.getReasoning(), findings);
        screenParameters(action.getParameters(), findings);
        screenProjectBoundary(filePath, context, findings);
        screenContentSize(command, action, findings);
        logFindings(command, findings);
        return findings.result();
    }

    /**
     * Refuses a verb the settings do not allow or that is dangerous in itself. Asked of
     * {@link AllowedActions} rather than matched here, so this path and the agent harness cannot
     * disagree about what the setting permits.
     */
    private static void screenVerb(String command, SecurityConfig security,
                                   SecurityFindings findings) {
        String notAllowed = AllowedActions.reasonToRefuse(security, command);
        if (notAllowed != null) {
            findings.refuse(notAllowed);
        }
        if (DangerousCommands.isDangerous(command)) {
            findings.refuse("Dangerous command detected: " + command);
        }
    }

    /**
     * Screens the line the action says it will run; this does not decide for itself. Deciding for
     * itself is what let the screen be skipped: it asked whether the verb was literally "bash",
     * "shell" or "execute", while CommandAliases -- the class that exists BECAUSE a synonym silently
     * skipped this very check -- also maps "run" and "exec" onto the shell runner. And it read only
     * the "command" parameter, which an ACTION_START block does not produce: that front end writes
     * the line into "args", so the agentic loop's own shape was screened as if it carried no command
     * at all.
     */
    private void screenShellLine(ParsedAction action, SecurityFindings findings) {
        String bashCommand = action.shellCommandLine();
        if (bashCommand != null) {
            shellLines.screen(bashCommand, findings);
        }
    }

    private static void screenReasoning(String reasoning, SecurityFindings findings) {
        if (reasoning != null && INJECTION_PATTERN.matcher(reasoning).find()) {
            findings.refuse("Potential prompt injection detected in reasoning");
        }
    }

    private static void screenParameters(Map<String, Object> parameters, SecurityFindings findings) {
        for (Map.Entry<String, Object> param : parameters.entrySet()) {
            if (param.getValue() != null) {
                String value = param.getValue().toString();
                if (DANGEROUS_INCLUSION_PATTERN.matcher(value).find()) {
                    findings.warn("Suspicious pattern in parameter '" + param.getKey() + "': " + value,
                                  SecurityLevel.MEDIUM);
                }
            }
        }
    }

    /**
     * A path outside the project is put to the person before the action runs, as a protected path
     * is, so it is a warning here and not a refusal.
     */
    private void screenProjectBoundary(String filePath, ParsingContext context, SecurityFindings findings) {
        if (securityConfig.isAllowOutsideProject() || filePath == null) {
            return;
        }
        String workingDir = context.getWorkingDirectory();
        if (workingDir != null && !PathScreen.isWithinProject(filePath, workingDir)) {
            findings.warn("Needs approval to open a file outside the project: " + filePath,
                          SecurityLevel.HIGH);
        }
    }

    private void screenContentSize(String command, ParsedAction action, SecurityFindings findings) {
        if (!(command.equals("write") || command.equals("multiedit")) || !action.hasParameter("content")) {
            return;
        }
        Object rawContent = action.getParameters().get("content");
        String content = rawContent == null ? "" : rawContent.toString();
        long maxSizeBytes = maxContentBytes();
        if (content.length() > maxSizeBytes) {
            findings.refuse("Content size exceeds maximum allowed size: "
                            + (maxSizeBytes / 1024 / 1024) + "MB");
        }
    }

    private void logFindings(String command, SecurityFindings findings) {
        if (findings.violationCount() > 0 || findings.warningCount() > 0) {
            debugLogger.warn("SecurityValidator",
                String.format("Security assessment for %s: Level=%s, Violations=%d, Warnings=%d",
                             command, findings.level(), findings.violationCount(),
                             findings.warningCount()));
        }
    }

    /**
     * Validates the raw AI response for security issues before parsing.
     */
    public boolean isResponseSafe(String response) {
        if (response == null) return true;
        
        // Check for obvious prompt injection attempts
        if (INJECTION_PATTERN.matcher(response).find()) {
            debugLogger.warn("SecurityValidator", "Prompt injection detected in AI response");
            return false;
        }
        
        // A reply longer than anything it could legitimately be carrying is refused before
        // it is parsed, so a runaway generation costs one parse rather than a strategy each.
        if (response.length() > maxContentBytes() + ENVELOPE_ALLOWANCE) {
            debugLogger.warn("SecurityValidator", "Unusually long AI response detected");
            return false;
        }
        
        return true;
    }

    /**
     * The largest content one action may carry, as this project has configured it.
     *
     * <p>Read rather than written down, because a second copy of a limit is a second limit. A
     * response ceiling of its own, smaller than the one a write is measured against, refuses a
     * reply carrying a file the configuration plainly allows before it is parsed -- and refuses
     * it as a security threat, which is not what a long file is.</p>
     */
    private long maxContentBytes() {
        return securityConfig.getMaxFileContentBytes();
    }
    
    // Result classes
    /**
     * What the screen concluded about one action.
     *
     * <h2>Why validity is derived rather than supplied</h2>
     *
     * <p>Supplied by the caller, it invites a computation such as</p>
     *
     * <pre>
     * violations.isEmpty()
     *     &amp;&amp; (riskLevel != HIGH || (securityConfig != null &amp;&amp; !securityConfig.isRequireConfirmation()))
     * </pre>
     *
     * <p>which permits a HIGH-risk action once the user turns {@code requireConfirmation} off.
     * A setting about whether to ask the user then decides whether the screen applies, and asking
     * for fewer prompts buys weaker screening. A path held for the person raises the level to
     * HIGH with only a warning, so under that rule {@code requireConfirmation} would decide
     * whether the action is screened at all.</p>
     *
     * <p>Violations are the refusal. The risk level reports how dangerous the action looks. Whether
     * to ask the user belongs to the caller that has a user to ask.</p>
     */
    public static final class ValidationResult {
        private final boolean valid;
        private final SecurityLevel riskLevel;
        private final List<String> violations;
        private final List<String> warnings;
        
        /**
         * @param riskLevel  how dangerous the action looks, for reporting
         * @param violations what objected to it; one entry is enough to refuse
         * @param warnings   what is worth saying without refusing
         */
        public ValidationResult(SecurityLevel riskLevel,
                              List<String> violations, List<String> warnings) {
            this.riskLevel = riskLevel;
            this.violations = new ArrayList<>(violations);
            this.warnings = new ArrayList<>(warnings);
            this.valid = this.violations.isEmpty();
        }
        
        public boolean isValid() { return valid; }
        public SecurityLevel getRiskLevel() { return riskLevel; }
        public List<String> getViolations() { return new ArrayList<>(violations); }
        public List<String> getWarnings() { return new ArrayList<>(warnings); }
        
        public boolean hasViolations() { return !violations.isEmpty(); }
        public boolean hasWarnings() { return !warnings.isEmpty(); }
        
        public String getSummary() {
            StringBuilder sb = new StringBuilder();
            sb.append("SecurityValidation{valid=").append(valid)
              .append(", risk=").append(riskLevel);
            if (hasViolations()) {
                sb.append(", violations=").append(violations.size());
            }
            if (hasWarnings()) {
                sb.append(", warnings=").append(warnings.size());
            }
            sb.append("}");
            return sb.toString();
        }
    }
    
    public enum SecurityLevel {
        LOW,      // Safe to execute
        MEDIUM,   // Caution advised, may require confirmation
        HIGH      // Dangerous, should be blocked or require explicit confirmation
    }
}