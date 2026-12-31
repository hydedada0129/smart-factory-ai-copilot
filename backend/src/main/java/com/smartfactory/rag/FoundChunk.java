/* Responsibility: one section of a document that a search found; {@code index} is its number in the document, from 1. */
package com.smartfactory.rag;

public record FoundChunk(long documentId, String document, int index, String content) {
}
