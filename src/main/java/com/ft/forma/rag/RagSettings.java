package com.ft.forma.rag;

/**
 * RAG Milestone 1: typed, inert RAG settings. Nothing consumes them yet; ingestion, embeddings and retrieval arrive in
 * later milestones. RAG is disabled unless {@code RAG_ENABLED} is exactly "true".
 *
 * <p>Parsing is lenient while disabled so a bad value can never stop the existing backend from starting. When enabled,
 * the embedding dimension must equal the database column (knowledge_chunks.embedding = vector(768)).
 */
public record RagSettings(boolean enabled, String embeddingModel, int embeddingDimensions) {

    /** Fixed by db/migrations/028_rag_knowledge_foundation.sql. */
    public static final int SCHEMA_EMBEDDING_DIMENSIONS = 768;
    public static final String DEFAULT_EMBEDDING_MODEL = "gemini-embedding-001";

    public static RagSettings fromRaw(String enabled, String embeddingModel, String embeddingDimensions) {
        boolean on = enabled != null && "true".equalsIgnoreCase(enabled.trim());
        String model = embeddingModel == null || embeddingModel.isBlank() ? DEFAULT_EMBEDDING_MODEL : embeddingModel.trim();
        int dimensions = parseDimensions(embeddingDimensions, on);
        if (on && dimensions != SCHEMA_EMBEDDING_DIMENSIONS) {
            throw new IllegalStateException("RAG_EMBEDDING_DIMENSIONS must be " + SCHEMA_EMBEDDING_DIMENSIONS
                    + " (the knowledge_chunks.embedding column is vector(" + SCHEMA_EMBEDDING_DIMENSIONS + ")), got " + dimensions);
        }
        return new RagSettings(on, model, dimensions);
    }

    private static int parseDimensions(String raw, boolean enabled) {
        if (raw == null || raw.isBlank()) {
            return SCHEMA_EMBEDDING_DIMENSIONS;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            if (enabled) {
                throw new IllegalStateException("RAG_EMBEDDING_DIMENSIONS is not a number: " + raw.trim());
            }
            return SCHEMA_EMBEDDING_DIMENSIONS;
        }
    }
}
