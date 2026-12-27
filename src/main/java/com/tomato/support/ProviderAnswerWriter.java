package com.tomato.support;

/** An answer writer backed by one model provider. */
public interface ProviderAnswerWriter extends AnswerWriter {

    /** The name used in the support.provider setting. */
    String provider();

    /** False when no API key is set. */
    boolean configured();
}
