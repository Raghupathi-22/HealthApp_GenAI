package com.healthai.platform.dto;



/**
 * Number of appointments in a month ({@code yyyy-MM}).
 */
public record MonthCountDto(
        String month,
        long count){}
