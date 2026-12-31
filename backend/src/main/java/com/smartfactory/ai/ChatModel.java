/* Responsibility: asks the AI provider for a query. Model name and address are settings (application.yml). */
package com.smartfactory.ai;

import static com.smartfactory.ai.AiProvider.message;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.smartfactory.ai.AiProvider.AnswerFormat;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ChatModel implements AiModel {

    private static final AnswerFormat ANSWER_FORMAT = new AnswerFormat("query_proposal", Map.of(
            "type", "object",
            "properties", Map.of(
                    "can_answer", Map.of("type", "boolean"),
                    "sql", Map.of("type", "string"),
                    "title", Map.of("type", "string"),
                    "chart", Map.of("type", "string", "enum", List.of("NONE", "BAR", "LINE")),
                    "chart_label", Map.of("type", "string"),
                    "chart_value", Map.of("type", "string"),
                    "reason", Map.of("type", "string")),
            "additionalProperties", false,
            "required", List.of("can_answer", "sql", "title", "chart", "chart_label", "chart_value", "reason")));

    private final AiProvider provider;
    private final AiPrompt prompt;
    private final String model;

    public ChatModel(AiProvider provider, @Value("${smartfactory.ai.model.name}") String model, AiPrompt prompt) {
        this.provider = provider;
        this.model = model;
        this.prompt = prompt;
    }

    @Override
    public boolean isConfigured() {
        return provider.isConfigured();
    }

    @Override
    public String name() {
        return model;
    }

    @Override
    public AiProposal propose(String question, FailedAttempt failed) {
        List<Map<String, Object>> conversation = new ArrayList<>();
        conversation.add(message("system", prompt.instructions()));
        conversation.add(message("user", "Question: " + question));
        if (failed != null) {
            conversation.add(message("assistant", "SQL: " + failed.sql()));
            conversation.add(message("user", "That query did not work: " + failed.problem()
                    + ". Answer the same question with a corrected query."));
        }
        return provider.chat(model, conversation, ANSWER_FORMAT, AiProposal.class);
    }
}
