/* Responsibility: what the API returns about a document that was just imported. */
package com.smartfactory.rag;

public record ImportedDocument(long id, String fileName, int chunkCount) {
}
