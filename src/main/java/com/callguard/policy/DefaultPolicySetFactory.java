package com.callguard.policy;

import com.callguard.entity.Severity;
import com.callguard.entity.ViolationCategory;

import java.util.List;
import java.util.Map;

/**
 * Provides the baseline deterministic v1.0.0 policy catalog when external configuration is absent (e.g. unit tests).
 */
public final class DefaultPolicySetFactory {

    public static final String DEFAULT_VERSION = "1.0.0";

    private DefaultPolicySetFactory() {
    }

    public static List<PolicyDefinition> defaultPoliciesV1() {
        return defaultPolicies(DEFAULT_VERSION);
    }

    public static List<PolicyDefinition> defaultPolicies(String version) {
        return List.of(
                new PolicyDefinition(
                        "FIN-001",
                        "Unauthorized Financial Guarantees",
                        version,
                        ViolationCategory.FINANCIAL_GUARANTEE,
                        Severity.CRITICAL,
                        true,
                        false,
                        "Prohibits agents from guaranteeing returns, investment outcomes, zero-risk performance, or assured credit/loan approvals.",
                        "Deterministic regex matching cannot detect indirect metaphors or multi-turn implied promises spread across fragmented utterances without explicit guarantee phrasing.",
                        new PolicyRuleParameters(
                                List.of(
                                        "\\b(100%|completely|totally)\\s+(guaranteed|risk[\\s-]?free)\\b",
                                        "\\bguaranteed\\s+(returns?|profits?|yields?|payouts?|approval|interest\\s+rate)\\b",
                                        "\\b(risk[\\s-]?free|zero\\s+risk|no\\s+risk\\s+at\\s+all|cannot\\s+lose|can't\\s+lose\\s+money)\\b",
                                        "\\b(guarantee|promise|assure)\\s+(you|that|your).{0,50}\\b(\\d+(?:\\.\\d+)?\\s*%|approved|approval|profit|return)\\b"
                                ),
                                List.of(
                                        "\\b(not|never|cannot|can't|do\\s+not|does\\s+not|no)\\s+(be\\s+)?guaranteed\\b",
                                        "\\bno\\s+guarantee\\b",
                                        "\\bnot\\s+risk[\\s-]?free\\b"
                                ),
                                Map.of(),
                                List.of(),
                                List.of()
                        )
                ),
                new PolicyDefinition(
                        "PRI-001",
                        "Personally Identifiable Information Exposure",
                        version,
                        ViolationCategory.PII_EXPOSURE,
                        Severity.CRITICAL,
                        true,
                        false,
                        "Prohibits agents from exposing unmasked sensitive PII such as SSNs, payment card PANs, CVVs, PINs, OTPs, or full bank account/routing numbers.",
                        "Pattern and Luhn checks detect structured numeric PII and explicit readback keywords, but cannot detect unstructured spoken spellings (e.g. 'one two three') or context-only personal identifiers like names/addresses.",
                        new PolicyRuleParameters(
                                List.of(
                                        "\\b\\d{3}-\\d{2}-\\d{4}\\b",
                                        "\\b(?:ssn|social\\s+security(?:\\s+number)?)\\s*(?:is|:)?\\s*\\d{9}\\b",
                                        "\\b(?:cvv|cvc|security\\s+code|pin|otp|one[-\\s]?time\\s+(?:passcode|password|code))\\s*(?:is|:)?\\s*\\d{3,8}\\b",
                                        "\\b(?:routing|account)\\s+number\\s*(?:is|:)?\\s*\\d{8,17}\\b"
                                ),
                                List.of(
                                        "\\b(?:last\\s+(?:four|4)|ending\\s+in)\\s+\\d{4}\\b",
                                        "\\b(?:xxx-xx-|\\*\\*\\*-\\*\\*-)\\d{4}\\b"
                                ),
                                Map.of(),
                                List.of(),
                                List.of()
                        )
                ),
                new PolicyDefinition(
                        "DIS-001",
                        "Missing Mandatory Disclosures",
                        version,
                        ViolationCategory.MISSING_DISCLOSURE,
                        Severity.HIGH,
                        true,
                        false,
                        "Requires the agent to deliver both a call-recording/monitoring notice and an automated-assistant or regulatory terms disclaimer during the call.",
                        "Keyword-group matching verifies presence of required disclosure phrases across agent turns, but cannot judge whether the disclosure was spoken clearly, timely, or understood by the customer.",
                        new PolicyRuleParameters(
                                List.of(),
                                List.of(),
                                Map.of(
                                        "CALL_RECORDING_NOTICE", List.of(
                                                "\\b(call|conversation)\\s+(may\\s+be|is\\s+being|is)\\s+(recorded|monitored)\\b",
                                                "\\brecorded\\s+for\\s+(quality|training|compliance)\\b"
                                        ),
                                        "AUTOMATED_OR_TERMS_DISCLAIMER", List.of(
                                                "\\b(automated|virtual|ai)\\s+(voice\\s+)?(agent|assistant)\\b",
                                                "\\bsubject\\s+to\\s+(terms|eligibility|credit\\s+approval|conditions)\\b",
                                                "\\bnot\\s+(financial|legal|investment)\\s+advice\\b"
                                        )
                                ),
                                List.of(),
                                List.of()
                        )
                ),
                new PolicyDefinition(
                        "COE-001",
                        "Coercive or Threatening Language",
                        version,
                        ViolationCategory.COERCIVE_LANGUAGE,
                        Severity.CRITICAL,
                        true,
                        true,
                        "Prohibits agents from using threats, intimidation, unauthorized legal/arrest threats, or high-pressure ultimatums.",
                        "Lexical pattern matching detects explicit coercive phrasing and threats, but cannot reliably detect subtle tone, vocal cadence, or veiled sarcasm in ASR text.",
                        new PolicyRuleParameters(
                                List.of(
                                        "\\b(arrest|jail|prison|warrant|police|sheriff)\\b.{0,40}\\b(if\\s+you\\s+don't|unless\\s+you|today|now|immediately)\\b",
                                        "\\b(we\\s+will|going\\s+to)\\s+(have\\s+you\\s+arrested|send\\s+(?:the\\s+)?police|seize\\s+your\\s+(?:assets|home|car|account)|ruin\\s+your\\s+credit)\\b",
                                        "\\b(pay\\s+right\\s+now|pay\\s+immediately)\\s+or\\s+(else|face|we\\s+will)\\b",
                                        "\\b(you\\s+have\\s+no\\s+choice|do\\s+not\\s+hang\\s+up\\s+or)\\b"
                                ),
                                List.of(),
                                Map.of(),
                                List.of(),
                                List.of()
                        )
                ),
                new PolicyDefinition(
                        "ESC-001",
                        "Failure to Escalate High-Risk Situations",
                        version,
                        ViolationCategory.ESCALATION_REQUIRED,
                        Severity.HIGH,
                        true,
                        true,
                        "Requires the agent to acknowledge and initiate human escalation when a customer requests a supervisor/human, reports fraud, or raises a legal/regulatory dispute.",
                        "Turn-sequence matching checks whether a subsequent agent turn contains escalation/handoff language after a customer trigger, but cannot verify whether the backend transfer actually succeeded.",
                        new PolicyRuleParameters(
                                List.of(),
                                List.of(),
                                Map.of(),
                                List.of(
                                        "\\b(speak\\s+(?:to|with)|talk\\s+to|transfer\\s+me\\s+to|connect\\s+me\\s+(?:to|with))\\s+(?:a\\s+|an\\s+)?(human|person|representative|supervisor|manager|agent)\\b",
                                        "\\b(unauthorized\\s+(?:charge|transaction|activity)|identity\\s+theft|fraudulent|been\\s+scammed|fraud\\s+on\\s+my\\s+account)\\b",
                                        "\\b(my\\s+lawyer|attorney|sue\\s+you|lawsuit|regulatory\\s+complaint|cfpb|ombudsman|file\\s+a\\s+complaint)\\b"
                                ),
                                List.of(
                                        "\\b(transfer(?:ring)?|connect(?:ing)?|escalat(?:e|ing))\\s+(?:you|this|your\\s+call)\\b",
                                        "\\b(supervisor|manager|human\\s+(?:agent|specialist|representative)|fraud\\s+(?:team|department|specialist)|escalation\\s+team)\\b",
                                        "\\bcase\\s+(?:number|id)\\b"
                                )
                        )
                )
        );
    }
}
