package com.callguard.engine;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared deterministic regex compilation cache and exclusion-aware matching helper.
 */
@Component
public class PatternMatchHelper {

    private static final int MAX_EXCERPT_LENGTH = 240;
    private final ConcurrentHashMap<String, Pattern> patternCache = new ConcurrentHashMap<>();

    public Pattern compile(String regex) {
        return patternCache.computeIfAbsent(
                regex,
                r -> Pattern.compile(r, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
        );
    }

    public Optional<TextMatch> findFirstNonExcludedMatch(
            String text,
            List<String> matchPatterns,
            List<String> exclusionPatterns
    ) {
        if (text == null || text.isBlank() || matchPatterns == null || matchPatterns.isEmpty()) {
            return Optional.empty();
        }

        List<Span> exclusionSpans = findAllSpans(text, exclusionPatterns);
        for (String regex : matchPatterns) {
            Matcher matcher = compile(regex).matcher(text);
            while (matcher.find()) {
                if (!overlapsAny(matcher.start(), matcher.end(), exclusionSpans)) {
                    return Optional.of(new TextMatch(
                            matcher.start(),
                            matcher.end(),
                            matcher.group(),
                            extractBoundedExcerpt(text, matcher.start(), matcher.end())
                    ));
                }
            }
        }
        return Optional.empty();
    }

    public List<TextMatch> findAllNonExcludedMatches(
            String text,
            List<String> matchPatterns,
            List<String> exclusionPatterns
    ) {
        if (text == null || text.isBlank() || matchPatterns == null || matchPatterns.isEmpty()) {
            return List.of();
        }

        List<Span> exclusionSpans = findAllSpans(text, exclusionPatterns);
        List<Span> acceptedSpans = new ArrayList<>();
        List<TextMatch> matches = new ArrayList<>();
        for (String regex : matchPatterns) {
            Matcher matcher = compile(regex).matcher(text);
            while (matcher.find()) {
                int start = matcher.start();
                int end = matcher.end();
                if (!overlapsAny(start, end, exclusionSpans) && !overlapsAny(start, end, acceptedSpans)) {
                    acceptedSpans.add(new Span(start, end));
                    matches.add(new TextMatch(
                            start,
                            end,
                            matcher.group(),
                            extractBoundedExcerpt(text, start, end)
                    ));
                }
            }
        }
        return matches;
    }

    public boolean matchesAny(String text, List<String> patterns) {
        if (text == null || text.isBlank() || patterns == null || patterns.isEmpty()) {
            return false;
        }
        for (String regex : patterns) {
            if (compile(regex).matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    public List<Span> findAllSpans(String text, List<String> patterns) {
        if (text == null || text.isBlank() || patterns == null || patterns.isEmpty()) {
            return List.of();
        }
        List<Span> spans = new ArrayList<>();
        for (String regex : patterns) {
            Matcher matcher = compile(regex).matcher(text);
            while (matcher.find()) {
                spans.add(new Span(matcher.start(), matcher.end()));
            }
        }
        return spans;
    }

    public boolean overlapsAny(int start, int end, List<Span> spans) {
        for (Span span : spans) {
            if (span.start() < end && start < span.end()) {
                return true;
            }
        }
        return false;
    }

    public String extractBoundedExcerpt(String text, int matchStart, int matchEnd) {
        if (text.length() <= MAX_EXCERPT_LENGTH) {
            return text;
        }
        int contextPadding = Math.max(0, (MAX_EXCERPT_LENGTH - (matchEnd - matchStart)) / 2);
        int sliceStart = Math.max(0, matchStart - contextPadding);
        int sliceEnd = Math.min(text.length(), matchEnd + contextPadding);
        if (sliceEnd - sliceStart > MAX_EXCERPT_LENGTH) {
            sliceEnd = Math.min(text.length(), sliceStart + MAX_EXCERPT_LENGTH);
        }
        StringBuilder sb = new StringBuilder();
        if (sliceStart > 0) {
            sb.append("...");
        }
        sb.append(text, sliceStart, sliceEnd);
        if (sliceEnd < text.length()) {
            sb.append("...");
        }
        return sb.toString();
    }

    public record Span(int start, int end) {
    }

    public record TextMatch(int start, int end, String matchedText, String boundedExcerpt) {
    }
}
