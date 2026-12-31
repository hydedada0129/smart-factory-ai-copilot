/* Responsibility: how documents are cut: size, overlap, good places to cut, and that nothing gets lost. */
package com.smartfactory.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TextChunkerTest {

    private final TextChunker chunker = new TextChunker();

    private static String numbered(int count, String pattern) {
        return IntStream.rangeClosed(1, count).mapToObj(pattern::formatted).collect(Collectors.joining());
    }

    @Test
    void aShortTextIsOneChunk() {
        assertThat(chunker.split("\n Check the pump. \n")).containsExactly("Check the pump.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\n\n\t"})
    void noTextGivesNoChunks(String text) {
        assertThat(chunker.split(text)).isEmpty();
    }

    @Test
    void tokensAreEstimatedByScript() {
        assertThat(TextChunker.estimateTokens("pump")).isEqualTo(1);
        assertThat(TextChunker.estimateTokens("更換真空泵")).isEqualTo(5);
        assertThat(TextChunker.estimateTokens("更換 pump oil")).isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"word%05d ", "第%05d步更換真空泵的油。", "Step %05d is done.\n", "x%05dx"})
    void chunksHaveTheRightSizeAndOverlapAndLoseNothing(String pattern) {
        int count = 2000;
        List<String> chunks = chunker.split(numbered(count, pattern));

        assertThat(chunks).hasSizeGreaterThan(3).allSatisfy(c ->
                assertThat(TextChunker.estimateTokens(c)).isLessThanOrEqualTo(TextChunker.CHUNK_TOKENS));
        assertThat(chunks.subList(0, chunks.size() - 1)).allSatisfy(c ->
                assertThat(TextChunker.estimateTokens(c)).isGreaterThan(TextChunker.CHUNK_TOKENS / 2 - 1));
        String all = String.join("|", chunks);
        assertThat(IntStream.rangeClosed(1, count).filter(n -> !all.contains("%05d".formatted(n))).toArray()).isEmpty();
        for (int i = 1; i < chunks.size(); i++) {
            String start = chunks.get(i).substring(0, 20);
            String before = chunks.get(i - 1);
            assertThat(before).as("chunk %d begins inside the one before", i).contains(start);
            assertThat(TextChunker.estimateTokens(before.substring(before.lastIndexOf(start))))
                    .isBetween(TextChunker.OVERLAP_TOKENS - 15, TextChunker.OVERLAP_TOKENS);
        }
    }

    @Test
    void cutsBetweenParagraphsIfPossible() {
        String paragraph = "The pump needs oil every 90 days. ".repeat(12).strip();       // about 100 tokens
        List<String> chunks = chunker.split((paragraph + "\n\n").repeat(12));
        assertThat(chunks).hasSizeGreaterThan(2).allSatisfy(c -> assertThat(c).endsWith("days."));
        assertThat(chunks.getFirst().split("\n\n")).hasSize(4).containsOnly(paragraph);
    }

    @Test
    void neverCutsACharacterInHalf() {
        List<String> chunks = chunker.split("🔧".repeat(1200));
        assertThat(chunks).hasSizeGreaterThan(2)
                .allSatisfy(c -> assertThat(c.codePoints().allMatch(cp -> cp == "🔧".codePointAt(0))).isTrue());
    }
}
