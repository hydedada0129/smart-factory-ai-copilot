/*
 * Responsibility: one question from limits to answer: ask the AI for a query, check it, run it with the read-only
 * account, and keep a record. A query that is refused or does not work gets one second attempt.
 */
package com.smartfactory.ai;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.smartfactory.ai.AiAnswer.Status;
import com.smartfactory.ai.AiModel.FailedAttempt;
import com.smartfactory.ai.AiQuestion.Outcome;
import com.smartfactory.ai.AiQuestionRepository.Usage;
import com.smartfactory.ai.AiSqlException.Reason;
import com.smartfactory.auth.CurrentUser;
import com.smartfactory.common.Page;
import com.smartfactory.common.PageRequest;
import com.smartfactory.common.RateLimiter;
import com.smartfactory.common.RateLimiter.Decision;
import com.smartfactory.common.error.ApiException;
import com.smartfactory.common.error.RateLimitException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class AiQueryService {

    static final int MAX_QUESTION = 300;
    static final int PER_MINUTE = 5;
    static final int PER_DAY = 50;
    /** Everybody together. Stays below the free limit of about 500 a day that users report. */
    static final int MODEL_CALLS_PER_DAY = 400;
    private static final int ATTEMPTS = 2;
    private static final int MAX_TEXT = 200;
    private static final Logger log = LoggerFactory.getLogger(AiQueryService.class);

    private final AiModel model;
    private final SqlChecker checker;
    private final AiQueryRepository queries;
    private final AiQuestionRepository history;
    private final RateLimiter limiter;
    private final Set<Long> usersAsking = ConcurrentHashMap.newKeySet();

    public AiQueryService(AiModel model, SqlChecker checker, AiQueryRepository queries, AiQuestionRepository history,
                          RateLimiter limiter) {
        this.model = model;
        this.checker = checker;
        this.queries = queries;
        this.history = history;
        this.limiter = limiter;
    }

    public AiAnswer ask(String text, CurrentUser user) {
        String question = clean(text);
        if (!model.isConfigured()) {
            throw new AiUnavailableException("AI_NOT_CONFIGURED", "Questions are not set up on this server");
        }
        if (!usersAsking.add(user.id())) {
            throw new ApiException(HttpStatus.CONFLICT, "ANOTHER_QUESTION_RUNNING",
                    "Your previous question is still being answered");
        }
        try {
            checkLimits(user);
            return new Attempts(question, user).run();
        } finally {
            usersAsking.remove(user.id());
        }
    }

    public Page<AiQuestion> history(CurrentUser user, PageRequest page) {
        Long owner = user.isAdmin() ? null : user.id();
        return Page.of(history.page(owner, page), page, history.count(owner));
    }

    private void checkLimits(CurrentUser user) {
        Decision decision = limiter.attempt("ai:" + user.id(), PER_MINUTE, Duration.ofMinutes(1));
        if (!decision.allowed()) {
            throw new RateLimitException(decision.retryAfter());
        }
        Usage usage = history.lastDay(user.id());
        if (usage.byUser() >= PER_DAY) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_DAILY_LIMIT",
                    "You have asked " + PER_DAY + " questions in 24 hours; try again later");
        }
        if (usage.modelCalls() + ATTEMPTS > MODEL_CALLS_PER_DAY) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_DAILY_LIMIT",
                    "The daily limit for questions is used up; try again later");
        }
    }

    private static String clean(String text) {
        String question = text == null ? "" : text.strip();
        if (question.isEmpty() || question.length() > MAX_QUESTION
                || question.codePoints().anyMatch(c -> Character.getType(c) == Character.CONTROL
                        || Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_QUESTION",
                    "A question needs 1 to " + MAX_QUESTION + " characters of plain text on one line");
        }
        return question;
    }

    /** Text from the AI is shown as plain text, on one line and not too long. */
    private static String tidy(String text, String otherwise) {
        String line = text == null ? "" : text.replaceAll("[\\p{C}\\s]+", " ").strip();
        if (line.isEmpty()) {
            return otherwise;
        }
        return line.codePointCount(0, line.length()) <= MAX_TEXT ? line
                : line.substring(0, line.offsetByCodePoints(0, MAX_TEXT)) + "...";
    }

    /** The work on one question; keeps count so that every outcome is recorded with its cost. */
    private final class Attempts {

        private final String question;
        private final CurrentUser user;
        private final long startedAt = System.nanoTime();
        private int modelCalls;
        private String lastSql;

        private Attempts(String question, CurrentUser user) {
            this.question = question;
            this.user = user;
        }

        private AiAnswer run() {
            FailedAttempt failed = null;
            Reason lastReason = null;
            try {
                while (modelCalls < ATTEMPTS) {
                    modelCalls++;
                    AiProposal proposal = model.propose(question, failed);
                    if (!proposal.canAnswer()) {
                        lastSql = null;
                        return AiAnswer.cannotAnswer(save(Outcome.NOT_ANSWERABLE, null),
                                tidy(proposal.reason(), "The factory data cannot answer this question"));
                    }
                    lastSql = storable(proposal.sql());
                    try {
                        String sql = checker.check(proposal.sql());
                        lastSql = sql;
                        QueryResult result = queries.run(sql);
                        long id = save(Outcome.ANSWERED, result.rows().size());
                        return new AiAnswer(id, Status.ANSWERED, tidy(proposal.title(), question), null, sql,
                                ChartPicker.pick(proposal, result), result);
                    } catch (AiSqlException e) {
                        if (e.reason() == Reason.UNAVAILABLE) {
                            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DATA_UNAVAILABLE", e.getMessage());
                        }
                        log.info("Attempt {} refused: {}", modelCalls, e.reason());
                        lastReason = e.reason();
                        failed = new FailedAttempt(lastSql, e.getMessage());
                    }
                }
            } catch (ApiException e) {
                save(Outcome.FAILED, null);
                throw e;
            }
            return AiAnswer.cannotAnswer(save(Outcome.REFUSED, null), lastReason == Reason.TOO_LARGE
                    ? "This question needs too much data; ask about a shorter period or fewer machines"
                    : "This question could not be turned into a safe query; try to ask it differently");
        }

        private long save(Outcome outcome, Integer rows) {
            return history.save(user.id(), question, outcome, lastSql, rows,
                    (System.nanoTime() - startedAt) / 1_000_000, modelCalls, model.name());
        }

        /** PostgreSQL cannot store NUL characters, and a refused query may be of any length. */
        private static String storable(String sql) {
            String text = sql == null ? "" : sql.replace('\0', ' ');
            return text.length() <= SqlChecker.MAX_LENGTH ? text : text.substring(0, SqlChecker.MAX_LENGTH);
        }
    }
}
