package com.tomato.support;

/** Always available and grounded by construction. */
class TemplateAnswers {

    private TemplateAnswers() {
    }

    static String write(OrderFacts.Facts facts) {
        StringBuilder answer = new StringBuilder("Your order is ")
                .append(facts.status().name().replace('_', ' ').toLowerCase())
                .append(". ").append(facts.explanation());
        if (facts.etaSeconds() != null) {
            answer.append(" Estimated arrival in about ")
                    .append(Math.max(1, Math.round(facts.etaSeconds() / 60.0))).append(" minutes.");
        }
        return answer.toString();
    }
}
