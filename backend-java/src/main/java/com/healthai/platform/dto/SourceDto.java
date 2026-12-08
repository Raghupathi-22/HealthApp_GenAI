package com.healthai.platform.dto;



/**
 * RAG source citation attached to an assistant message.
 */
public record SourceDto(
        String documentId,
        String title,
        Integer page,
        String snippet,
        Double score){}
