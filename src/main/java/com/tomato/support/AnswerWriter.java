package com.tomato.support;

import java.util.Optional;

/** Turns facts into a reply. Empty when this writer cannot answer safely. */
public interface AnswerWriter {

    Optional<String> write(String question, OrderFacts.Facts facts);
}
