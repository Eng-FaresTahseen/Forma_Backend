package com.ft.forma.rag;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** RAG Milestone 1: exposes the (inert) RAG settings. No Gemini call, no embedding, no database access. */
@Configuration
public class RagConfig {

    @Bean
    public RagSettings ragSettings(
            @Value("${rag.enabled:false}") String enabled,
            @Value("${rag.embedding-model:gemini-embedding-001}") String embeddingModel,
            @Value("${rag.embedding-dimensions:768}") String embeddingDimensions) {
        return RagSettings.fromRaw(enabled, embeddingModel, embeddingDimensions);
    }
}
