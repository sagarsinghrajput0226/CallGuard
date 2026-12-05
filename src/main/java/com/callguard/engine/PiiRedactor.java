package com.callguard.engine;

import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic PII redaction utility applied to violation excerpts and explanations
 * across all policy categories so embedded sensitive identifiers are masked while
 * preserving surrounding compliance context.
 * <p>
 * Limitation: regex and Luhn checks cannot guarantee detection of all PII formats,
 * spoken-word digits, or contextual personal identifiers such as names and addresses.
 */
@Component
public class PiiRedactor {

    private static final Pattern SSN_HYPHEN_PATTERN =
            Pattern.compile("\\b\\d{3}-\\d{2}-(\\d{4})\\b");

    private static final Pattern SSN_KEYWORD_PATTERN =
            Pattern.compile("\\b(ssn|social\\s+security(?:\\s+number)?)(\\s*(?:is|:)?\\s*)\\d{5}(\\d{4})\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern SECRET_CODE_PATTERN =
            Pattern.compile("\\b(cvv|cvc|security\\s+code|pin|otp|one[-\\s]?time\\s+(?:passcode|password|code))(\\s*(?:is|:)?\\s*)\\d{3,8}\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern BANK_NUMBER_PATTERN =
            Pattern.compile("\\b(routing|account)(\\s+number\\s*(?:is|:)?\\s*)\\d{4,13}(\\d{4})\\b",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern CARD_CANDIDATE_PATTERN =
            Pattern.compile("\\b(?:\\d[ -]{0,2}){12,18}\\d\\b");

    public String redact(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String result = SSN_HYPHEN_PATTERN.matcher(text).replaceAll("***-**-$1");
        result = SSN_KEYWORD_PATTERN.matcher(result).replaceAll("$1$2*****$3");
        result = SECRET_CODE_PATTERN.matcher(result).replaceAll("$1$2[REDACTED]");
        result = BANK_NUMBER_PATTERN.matcher(result).replaceAll("$1$2[REDACTED ending in $3]");
        result = redactLuhnCards(result);
        return result;
    }

    private String redactLuhnCards(String input) {
        Matcher matcher = CARD_CANDIDATE_PATTERN.matcher(input);
        StringBuilder sb = new StringBuilder(input.length());
        int lastEnd = 0;
        boolean replacedAny = false;

        while (matcher.find()) {
            String candidate = matcher.group();
            String digitsOnly = candidate.replaceAll("\\D", "");
            if (digitsOnly.length() >= 13 && digitsOnly.length() <= 19 && PiiExposureEvaluator.passesLuhn(digitsOnly)) {
                sb.append(input, lastEnd, matcher.start());
                sb.append(maskPan(digitsOnly));
                lastEnd = matcher.end();
                replacedAny = true;
            }
        }
        if (!replacedAny) {
            return input;
        }
        sb.append(input, lastEnd, input.length());
        return sb.toString();
    }

    private static String maskPan(String digits) {
        int len = digits.length();
        return digits.substring(0, 4) + "*".repeat(Math.max(0, len - 8)) + digits.substring(len - 4);
    }
}
