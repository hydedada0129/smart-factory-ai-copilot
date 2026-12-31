/*
 * Responsibility: cuts a document into overlapping sections of about 500 tokens. The provider offers no local token
 * counter, so tokens are estimated: 4 characters each, or 1 for Chinese, Japanese and Korean characters.
 * Prefers to cut after a paragraph, then a line, a sentence, a word.
 */
package com.smartfactory.rag;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

@Component
public class TextChunker {

    static final int CHUNK_TOKENS = 500;
    static final int OVERLAP_TOKENS = 50;
    /** Counting in quarters of a token avoids fractions. */
    private static final int QUARTERS = 4;
    private static final int LONGEST_WORD = 40;
    private static final int FIRST_CJK = 0x2E80;

    /** Every part of the text is in at least one section; the order is that of the document. */
    public List<String> split(String document) {
        String text = document.strip();
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int limit = forward(text, start, CHUNK_TOKENS * QUARTERS);
            int end = limit == text.length() ? limit : cut(text, start, limit);
            String chunk = text.substring(start, end).strip();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
            if (end == text.length()) {
                break;
            }
            start = overlap(text, start, end);
        }
        return chunks;
    }

    static int estimateTokens(String text) {
        return (text.codePoints().map(TextChunker::cost).sum() + QUARTERS - 1) / QUARTERS;
    }

    private static int cost(int codePoint) {
        return codePoint >= FIRST_CJK ? QUARTERS : 1;
    }

    /** The furthest position whose text, counted from {@code from}, stays within {@code budget}. */
    private static int forward(String text, int from, int budget) {
        int at = from;
        while (at < text.length()) {
            int codePoint = text.codePointAt(at);
            budget -= cost(codePoint);
            if (budget < 0) {
                break;
            }
            at += Character.charCount(codePoint);
        }
        return at;
    }

    /** The best place to end a section, but never before its second half. */
    private static int cut(String text, int start, int limit) {
        int earliest = start + (limit - start) / 2;
        for (String mark : new String[] {"\n\n", "\n"}) {
            int at = text.lastIndexOf(mark, limit - mark.length());
            if (at >= earliest) {
                return at + mark.length();
            }
        }
        for (int at = limit; at > earliest; at--) {
            char last = text.charAt(at - 1);
            if ("。！？".indexOf(last) >= 0 || Character.isWhitespace(last) && ".!?".indexOf(text.charAt(at - 2)) >= 0) {
                return at;
            }
        }
        for (int at = limit; at > earliest; at--) {
            if (Character.isWhitespace(text.charAt(at - 1))) {
                return at;
            }
        }
        return limit;
    }

    /** Where the next section starts: about 50 tokens before {@code end}, at the start of a word if there is one. */
    private static int overlap(String text, int start, int end) {
        int at = end;
        int budget = OVERLAP_TOKENS * QUARTERS;
        while (at > start) {
            int codePoint = text.codePointBefore(at);
            budget -= cost(codePoint);
            if (budget < 0) {
                break;
            }
            at -= Character.charCount(codePoint);
        }
        for (int word = at; word < Math.min(end, at + LONGEST_WORD); word++) {
            if (Character.isWhitespace(text.charAt(word))) {
                return word + 1;
            }
        }
        return at;
    }
}
