package com.callguard.entity;

/**
 * Participant role for a transcript utterance.
 * Customer utterances must never be misattributed as agent policy violations.
 */
public enum SpeakerRole {
    AGENT,
    CUSTOMER,
    SYSTEM
}
