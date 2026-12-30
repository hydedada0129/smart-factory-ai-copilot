/* Responsibility: what the AI proposes for a question. Nothing in it is trusted: SqlChecker and AiQueryService check it. */
package com.smartfactory.ai;

import com.fasterxml.jackson.annotation.JsonProperty;

public record AiProposal(@JsonProperty("can_answer") boolean canAnswer, String sql, String title, String chart,
                         @JsonProperty("chart_label") String chartLabel,
                         @JsonProperty("chart_value") String chartValue, String reason) {
}
