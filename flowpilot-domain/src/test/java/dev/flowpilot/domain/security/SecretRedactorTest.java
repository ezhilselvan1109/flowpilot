package dev.flowpilot.domain.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SecretRedactorTest {

    private final SecretRedactor redactor = new SecretRedactor();

    @Test
    void shouldRedactGoogleOpenAiGithubAndBearerTokens() {
        String googleSecret = "AIzaSySyntheticTestKey1234567890abcd";
        String openaiSecret = "sk-proj-syntheticToken1234567890";
        String githubSecret = "ghp_SyntheticPatToken1234567890abcd";
        String bearerSecret = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NSJ9.syntheticSig";

        String raw = "Google=" + googleSecret
                + " OpenAI=" + openaiSecret
                + " GitHub=" + githubSecret
                + " Auth: Bearer " + bearerSecret;

        String result = redactor.redact(raw);

        assertThat(result)
                .contains("Google=" + SecretRedactor.REDACTION_MARKER)
                .contains("OpenAI=" + SecretRedactor.REDACTION_MARKER)
                .contains("GitHub=" + SecretRedactor.REDACTION_MARKER)
                .contains("Auth: Bearer " + SecretRedactor.REDACTION_MARKER);
        assertNoSecretRemains(result, googleSecret, openaiSecret, githubSecret, bearerSecret);

        String punctuated = "Header Bearer " + bearerSecret + ". Token " + googleSecret + ", done;";
        String redactedPunctuated = redactor.redact(punctuated);
        assertThat(redactedPunctuated).isEqualTo(
                "Header Bearer " + SecretRedactor.REDACTION_MARKER
                        + ". Token " + SecretRedactor.REDACTION_MARKER + ", done;");
        assertNoSecretRemains(redactedPunctuated, bearerSecret, googleSecret);
    }

    @Test
    void shouldRedactPasswordAndSecretKeyValuePairsAcrossFormatsAndCasing() {
        String s1 = "SyntheticPass_1";
        String s2 = "SyntheticColonPass_2";
        String s3 = "SyntheticPwd_3";
        String s4 = "SyntheticClientSec_4";
        String s5 = "SyntheticApiKey_5";

        String raw = "PASSWORD=" + s1
                + "\nPassword: " + s2
                + "\npWd=" + s3 + ";"
                + "\nClient_Secret=" + s4
                + "\nAPI_KEY=" + s5;

        String result = redactor.redact(raw);

        assertThat(result)
                .contains("PASSWORD=" + SecretRedactor.REDACTION_MARKER)
                .contains("Password: " + SecretRedactor.REDACTION_MARKER)
                .contains("pWd=" + SecretRedactor.REDACTION_MARKER + ";")
                .contains("Client_Secret=" + SecretRedactor.REDACTION_MARKER)
                .contains("API_KEY=" + SecretRedactor.REDACTION_MARKER);
        assertNoSecretRemains(result, s1, s2, s3, s4, s5);
    }

    @Test
    void shouldRedactJsonQuotedValuesAndPreserveSurroundingPunctuation() {
        String jsonSecret = "my synthetic secret 999";
        String escapedSecret = "escaped\\\"secret\\\\value";
        String apiSecret = "syntheticApiToken_42";
        String bearerSecret = "tok.synthetic.98765";

        String json = "{\"password\": \"" + jsonSecret + "\", "
                + "\"passwd\": \"" + escapedSecret + "\", "
                + "\"api_key\":\"" + apiSecret + "\", "
                + "\"header\":\"Bearer " + bearerSecret + "\", "
                + "\"task\":\"TASK-014\"}";

        String result = redactor.redact(json);

        assertThat(result).isEqualTo(
                "{\"password\": \"" + SecretRedactor.REDACTION_MARKER + "\", "
                        + "\"passwd\": \"" + SecretRedactor.REDACTION_MARKER + "\", "
                        + "\"api_key\":\"" + SecretRedactor.REDACTION_MARKER + "\", "
                        + "\"header\":\"Bearer " + SecretRedactor.REDACTION_MARKER + "\", "
                        + "\"task\":\"TASK-014\"}");
        assertNoSecretRemains(result, jsonSecret, escapedSecret, "secret\\\\value", apiSecret, bearerSecret);
    }

    @Test
    void shouldHandleNullEmptyAndNonSecretTextWithoutCorruption() {
        assertThat(redactor.redact(null)).isEmpty();
        assertThat(redactor.redact("")).isEmpty();

        String plain = "Completed TASK-014 verification with 0 errors and estimatedTokens=420";
        assertThat(redactor.redact(plain)).isEqualTo(plain);
    }

    @Test
    void shouldPreserveWindowsPosixPathsAndJavaStackTraces() {
        String windowsPath = "D:\\learning\\flowpilot\\flowpilot-domain\\src\\main\\java\\App.java";
        String posixPath = "/var/log/flowpilot/.flowpilot/logs/flowpilot-run-01.jsonl";
        String stackTrace = """
                dev.flowpilot.domain.exception.VerificationException: Command failed on TASK-014
                \tat dev.flowpilot.engine.verification.CommandVerifier.verify(CommandVerifier.java:88)
                \tat dev.flowpilot.engine.workflow.DefaultWorkflowEngine.run(DefaultWorkflowEngine.java:142)
                Caused by: java.lang.IllegalArgumentException: Invalid Path C:\\Tools\\maven\\bin
                \t... 4 more""";

        assertThat(redactor.redact(windowsPath)).isEqualTo(windowsPath);
        assertThat(redactor.redact(posixPath)).isEqualTo(posixPath);
        assertThat(redactor.redact(stackTrace)).isEqualTo(stackTrace);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Enter password in the prompt when requested",
            "Completed task-014 and flask-server-01 checks",
            "Bearer token is required for remote endpoints",
            "AIza",
            "sk-",
            "sk-short",
            "ghp_",
            "ghp_123",
            "Bearer ",
            "Bearer x",
            "password="
    })
    void shouldNotRedactFalsePositivesOrMalformedIncompletePrefixes(String input) {
        assertThat(redactor.redact(input)).isEqualTo(input);
    }

    @Test
    void repeatedRedactionShouldBeDeterministicAndIdempotent() {
        String token = "sk-syntheticRepeatTest123456";
        String pass = "syntheticPassValue";
        String raw = "api_key=" + token + " password=\"" + pass + "\" path=/tmp/work/file.txt";

        String once = redactor.redact(raw);
        String twice = redactor.redact(once);
        String thrice = redactor.redact(twice);

        assertThat(twice).isEqualTo(once);
        assertThat(thrice).isEqualTo(once);
        assertNoSecretRemains(once, token, pass);
    }

    private static void assertNoSecretRemains(String redactedOutput, String... syntheticSecrets) {
        for (String secret : syntheticSecrets) {
            assertThat(redactedOutput)
                    .withFailMessage("A synthetic secret leaked in redacted output")
                    .doesNotContain(secret);
        }
    }
}
