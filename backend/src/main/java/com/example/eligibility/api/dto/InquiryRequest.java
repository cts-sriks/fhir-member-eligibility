package com.example.eligibility.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * An Agent Mode question.
 *
 * <p>The question reaches the model verbatim. Nothing is prepended, appended, or templated into it here:
 * the system prompt is a fixed, versioned classpath resource, and interpolating request content into it
 * would both destroy the cached prefix and hand a caller a way to edit the instructions (risk R-6).
 *
 * @param question the representative's question in their own words. Bounded because an unbounded field
 *     is a cost and a context-window problem, not because long questions are invalid
 */
public record InquiryRequest(
    @NotBlank(message = "question is required")
        @Size(max = 4000, message = "question must be at most 4000 characters")
        String question) {}
