package com.example.eligibility.api;

import com.example.eligibility.security.OutOfScopeException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Translates failures into RFC 9457 problem responses.
 *
 * <p>Two rules govern every response built here, and both exist because the obvious implementation
 * violates them:
 *
 * <ol>
 *   <li><strong>No member data in a problem body.</strong> Exception messages become response bodies
 *       and reach logs, browser consoles, and error trackers. An authorization refusal that names the
 *       member it just declined to disclose has defeated itself.
 *   <li><strong>A failure is never a determination.</strong> An unreachable source produces an error,
 *       not {@code NO_MEMBER_MATCH} (FR-036). Mapping infrastructure failure onto a domain outcome
 *       would tell a representative something false about the member.
 * </ol>
 *
 * <p>Every problem carries the {@code inquiryId} so a report of "it broke" is traceable to a recorded
 * trace without re-running anything.
 */
@RestControllerAdvice
public class ProblemHandler {

  private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);
  private static final String BASE = "https://example.org/problems/";

  @ExceptionHandler(OutOfScopeException.class)
  public ProblemDetail handleOutOfScope(OutOfScopeException ex) {
    // Logged without the member: the point of the refusal is that this caller may not see them.
    log.warn("authorization refused for inquiry {}", MDC.get("inquiryId"));
    return problem(HttpStatus.FORBIDDEN, "Not authorized for this member", ex.getMessage(), "out-of-scope");
  }

  @ExceptionHandler(InsufficientCriteriaException.class)
  public ProblemDetail handleInsufficientCriteria(InsufficientCriteriaException ex) {
    ProblemDetail detail =
        problem(
            HttpStatus.UNPROCESSABLE_ENTITY,
            "Insufficient search criteria",
            ex.getMessage(),
            "insufficient-criteria");
    // Naming what is missing is the whole value of this response — a bare 422 leaves the
    // representative guessing at a form they are staring at (FR-008).
    detail.setProperty("missingCriteria", ex.missingCriteria());
    return detail;
  }

  @ExceptionHandler(SourceUnavailableException.class)
  public ProblemDetail handleSourceUnavailable(SourceUnavailableException ex) {
    log.error("eligibility source unavailable for inquiry {}", MDC.get("inquiryId"), ex);
    HttpStatus status = ex.timedOut() ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY;
    return problem(
        status,
        "Eligibility source unavailable",
        "The eligibility repository could not be reached. No cached or partial data is returned.",
        "source-unavailable");
  }

  @ExceptionHandler(BudgetExceededException.class)
  public ProblemDetail handleBudgetExceeded(BudgetExceededException ex) {
    log.warn("budget exhausted for inquiry {}: {}", MDC.get("inquiryId"), ex.getMessage());
    return problem(
        HttpStatus.GATEWAY_TIMEOUT,
        "Inquiry budget exhausted",
        // Explicitly not a partial answer: partial agent work presented as a determination is exactly
        // what FR-020 forbids.
        "The inquiry exceeded its budget and was stopped. No partial determination is returned.",
        "budget-exceeded");
  }

  @ExceptionHandler(Exception.class)
  public ProblemDetail handleUnexpected(Exception ex) {
    log.error("unhandled failure for inquiry {}", MDC.get("inquiryId"), ex);
    return problem(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "Unexpected error",
        // The exception message is withheld: it may contain a member identifier interpolated by a
        // library that knows nothing about our redaction rules.
        "An unexpected error occurred. Quote the inquiry identifier when reporting it.",
        "unexpected");
  }

  private ProblemDetail problem(HttpStatus status, String title, String detailText, String slug) {
    ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, detailText);
    detail.setTitle(title);
    detail.setType(URI.create(BASE + slug));
    String inquiryId = MDC.get("inquiryId");
    if (inquiryId != null) {
      detail.setProperty("inquiryId", inquiryId);
    }
    return detail;
  }
}
