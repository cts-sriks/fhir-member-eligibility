package com.example.eligibility.api;

import com.example.eligibility.agent.AgentInquiryResult;
import com.example.eligibility.api.dto.InquiryRequest;
import com.example.eligibility.api.dto.InquiryResponse;
import com.example.eligibility.domain.model.ids.InquiryId;
import com.example.eligibility.observability.InquiryCorrelationFilter;
import com.example.eligibility.security.RepPrincipal;
import com.example.eligibility.security.RepPrincipalResolver;
import jakarta.validation.Valid;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent Mode HTTP surface (T085).
 *
 * <p>Thin, for the same reason the Query Mode controller is: every decision that matters — authorization,
 * the determination, the budget, the audit write — lives below this class, so Agent Mode reaches
 * identical behaviour without going through HTTP. A controller that decided anything would be a second
 * place for the two modes to diverge, which FR-003 forbids.
 *
 * <p>As in Query Mode, the response is <strong>200 for every terminal status</strong> that produced an
 * answer or a considered abstention. A refusal or an abstention is an outcome, not a transport failure,
 * and mapping either onto a 4xx would tell the client the request was malformed when it was not.
 */
@RestController
@RequestMapping("/api/v1/eligibility/inquiries")
public class AgentInquiryController {

  private final AgentInquiryService inquiryService;
  private final RepPrincipalResolver principals;

  public AgentInquiryController(AgentInquiryService inquiryService, RepPrincipalResolver principals) {
    this.inquiryService = inquiryService;
    this.principals = principals;
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
  public InquiryResponse ask(@Valid @RequestBody InquiryRequest request, @AuthenticationPrincipal Jwt jwt) {
    RepPrincipal principal = principals.resolve(jwt);
    InquiryId inquiryId = currentInquiryId();

    AgentInquiryResult result = inquiryService.ask(request.question(), principal, inquiryId);
    return InquiryResponse.from(inquiryId.value(), result);
  }

  /**
   * Retrieve a completed inquiry.
   *
   * <p>404 when unknown. Deliberately does not distinguish "never existed" from "expired from the
   * in-memory store" — the client's action is the same either way, and the distinction would leak how
   * long inquiries are retained.
   */
  @GetMapping(path = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<InquiryResponse> get(@PathVariable("id") UUID id) {
    return inquiryService
        .find(new InquiryId(id))
        .map(result -> ResponseEntity.ok(InquiryResponse.from(id, result)))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  /** Reuse the identifier the correlation filter bound, so response, logs, trace, and audit agree. */
  private static InquiryId currentInquiryId() {
    String fromMdc = MDC.get(InquiryCorrelationFilter.MDC_KEY);
    return fromMdc == null ? InquiryId.generate() : new InquiryId(UUID.fromString(fromMdc));
  }
}
