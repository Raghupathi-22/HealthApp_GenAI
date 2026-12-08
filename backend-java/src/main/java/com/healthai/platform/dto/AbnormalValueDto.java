package com.healthai.platform.dto;



/**
 * Lab value flagged as outside its reference range by the AI analysis.
 */
public record AbnormalValueDto(
        String name,
        String value,
        String referenceRange,
        String severity){}
