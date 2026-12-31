/* Responsibility: the answer to a question about the documents, with the sections it is based on. */
package com.smartfactory.rag;

import java.util.List;

public record RagAnswer(boolean answered, String answer, List<Citation> citations) {

    /** The fixed sentence for everything the documents do not say. */
    public static final String NOT_IN_DOCUMENTS = "文件中沒有相關資訊";

    public record Citation(long documentId, String document, int chunk) {
    }

    static RagAnswer notInDocuments() {
        return new RagAnswer(false, NOT_IN_DOCUMENTS, List.of());
    }
}
