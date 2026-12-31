/*
 * Responsibility: one question about the documents, from limits to answer: find the closest sections, have the AI answer
 * from them, check its sources, and write the audit log. Anything not backed by a found section becomes the fixed sentence.
 */
package com.smartfactory.rag;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.smartfactory.ai.AiProvider;
import com.smartfactory.ai.AiUnavailableException;
import com.smartfactory.audit.AuditLog;
import com.smartfactory.audit.AuditLog.Outcome;
import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.RateLimiter;
import com.smartfactory.common.RateLimiter.Decision;
import com.smartfactory.common.error.ApiException;
import com.smartfactory.common.error.RateLimitException;
import com.smartfactory.rag.AnswerModel.Draft;
import com.smartfactory.rag.RagAnswer.Citation;
import com.smartfactory.rag.RagUsageRepository.Usage;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class RagService {

    static final String ACTION = "RAG_ASK";
    static final int SECTIONS = 5;
    static final int MAX_QUESTION = 300;
    static final int PER_MINUTE = 5;
    static final int PER_DAY = 50;
    /** Everybody together; separate from the Ask page's own limit. */
    static final int PER_DAY_IN_TOTAL = 100;
    private static final int MAX_ANSWER = 2000;

    private final EmbeddingModel embeddings;
    private final AnswerModel model;
    private final AiProvider provider;
    private final DocumentRepository documents;
    private final RagUsageRepository usage;
    private final RateLimiter limiter;
    private final AuditLog audit;
    private final Set<Long> usersAsking = ConcurrentHashMap.newKeySet();

    public RagService(EmbeddingModel embeddings, AnswerModel model, AiProvider provider, DocumentRepository documents,
                      RagUsageRepository usage, RateLimiter limiter, AuditLog audit) {
        this.embeddings = embeddings;
        this.model = model;
        this.provider = provider;
        this.documents = documents;
        this.usage = usage;
        this.limiter = limiter;
        this.audit = audit;
    }

    public RagAnswer ask(String text, CurrentUser user, String ip) {
        Decision decision = limiter.attempt("rag:" + user.id(), PER_MINUTE, Duration.ofMinutes(1));
        if (decision.firstRefusal()) {
            audit.record(user.id(), ACTION, Outcome.DENIED, ip, Map.of("reason", "RATE_LIMITED"));
        }
        if (!decision.allowed()) {
            throw new RateLimitException(decision.retryAfter());
        }
        String question = text == null ? "" : text.strip();
        try {
            check(question, user);
        } catch (ApiException e) {
            audit.record(user.id(), ACTION, Outcome.DENIED, ip, Map.of("reason", e.code()));
            throw e;
        }
        if (!usersAsking.add(user.id())) {
            audit.record(user.id(), ACTION, Outcome.DENIED, ip, Map.of("reason", "ANOTHER_QUESTION_RUNNING"));
            throw new ApiException(HttpStatus.CONFLICT, "ANOTHER_QUESTION_RUNNING",
                    "Your previous question is still being answered");
        }
        try {
            RagAnswer answer = answer(question);
            audit.record(user.id(), ACTION, Outcome.SUCCESS, ip, details(question, answer));
            return answer;
        } catch (ApiException e) {
            audit.record(user.id(), ACTION, Outcome.FAILED, ip, Map.of("question", question, "reason", e.code()));
            throw e;
        } finally {
            usersAsking.remove(user.id());
        }
    }

    private void check(String question, CurrentUser user) {
        if (question.isEmpty() || question.length() > MAX_QUESTION
                || question.codePoints().anyMatch(c -> Character.getType(c) == Character.CONTROL
                        || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUESTION",
                    "A question needs 1 to " + MAX_QUESTION + " characters of plain text on one line");
        }
        if (!provider.isConfigured()) {
            throw new AiUnavailableException("AI_NOT_CONFIGURED", "Questions are not set up on this server");
        }
        Usage used = usage.lastDay(user.id());
        if (used.byUser() >= PER_DAY || used.byEverybody() >= PER_DAY_IN_TOTAL) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_DAILY_LIMIT",
                    "The daily limit for questions about documents is used up; try again later");
        }
    }

    private RagAnswer answer(String question) {
        if (documents.isEmpty()) {
            return RagAnswer.notInDocuments();
        }
        List<FoundChunk> found = documents.closest(embeddings.ofQuestion(question), SECTIONS);
        return checked(model.answer(question, found), found);
    }

    /** An answer counts only if every source it names is one of the sections that were found. */
    static RagAnswer checked(Draft draft, List<FoundChunk> found) {
        String answer = draft.answer() == null ? "" : draft.answer().replaceAll("[ \\p{C}&&[^\n]]+", " ").strip();
        List<Integer> sources = draft.sources() == null ? List.of() : draft.sources();
        if (!draft.answered() || answer.isEmpty() || answer.contains(RagAnswer.NOT_IN_DOCUMENTS) || sources.isEmpty()
                || sources.stream().anyMatch(n -> n == null || n < 1 || n > found.size())) {
            return RagAnswer.notInDocuments();
        }
        List<Citation> citations = sources.stream().distinct().sorted().map(n -> found.get(n - 1))
                .map(chunk -> new Citation(chunk.documentId(), chunk.document(), chunk.index())).toList();
        return new RagAnswer(true, shorten(answer), citations);
    }

    private static String shorten(String text) {
        return text.codePointCount(0, text.length()) <= MAX_ANSWER ? text
                : text.substring(0, text.offsetByCodePoints(0, MAX_ANSWER)) + "...";
    }

    private static Map<String, Object> details(String question, RagAnswer answer) {
        Map<String, Object> details = new HashMap<>();
        details.put("question", question);
        details.put("answered", answer.answered());
        if (answer.answered()) {
            details.put("sources", String.join(", ",
                    answer.citations().stream().map(c -> c.document() + " #" + c.chunk()).toList()));
        }
        return details;
    }
}
