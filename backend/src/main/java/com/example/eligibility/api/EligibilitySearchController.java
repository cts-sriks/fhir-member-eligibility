package com.example.eligibility.api;

import com.example.eligibility.api.dto.DeterminationResponse;
import com.example.eligibility.api.dto.SearchRequest;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.ids.InquiryId;
import com.example.eligibility.observability.InquiryCorrelationFilter;
import com.example.eligibility.security.RepPrincipal;
import com.example.eligibility.security.RepPrincipalResolver;
import jakarta.validation.Valid;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Query Mode HTTP surface (T055), per {@code contracts/rest-api.yaml}.
 *
 * <p>Thin by intention. Every decision that matters — the sufficiency rule, authorization, the
 * determination itself, and the audit write — lives below this class, so that Agent Mode reaches the
 * identical behaviour without going through HTTP. A controller that made decisions would be a second
 * place for the two modes to diverge, which is what FR-003 forbids.
 *
 * <p>Note the response is <strong>200 for every determination outcome</strong>, including
 * {@code NO_MEMBER_MATCH}. The request succeeded; the answer is in {@code outcome}. Mapping a
 * not-found <em>member</em> onto HTTP 404 would conflate "we looked and there is no such person" with
 * "this endpoint does not exist", and clients would then have to guess which they were seeing.
 */
@RestController
@RequestMapping("/api/v1/eligibility")
public class EligibilitySearchController {

  private final EligibilityQueryService queryService;
  private final RepPrincipalResolver principals;

  public EligibilitySearchController(EligibilityQueryService queryService, RepPrincipalResolver principals) {
    this.queryService = queryService;
    this.principals = principals;
  }

  @PostMapping(
      path = "/search",
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  public DeterminationResponse search(@Valid @RequestBody SearchRequest request, @AuthenticationPrincipal Jwt jwt) {

    RepPrincipal principal = principals.resolve(jwt);
    InquiryId inquiryId = currentInquiryId();

    EligibilityDetermination determination = queryService.search(request, principal, inquiryId);
    return DeterminationResponse.from(inquiryId.value(), "QUERY", determination);
  }

  /**
   * Reuse the identifier the correlation filter already bound, so the response, the logs, the trace,
   * and the audit record all name the same inquiry. Generating a fresh one here would produce an
   * answer the representative could quote but nobody could look up.
   */
  private static InquiryId currentInquiryId() {
    String fromMdc = MDC.get(InquiryCorrelationFilter.MDC_KEY);
    return fromMdc == null ? InquiryId.generate() : new InquiryId(UUID.fromString(fromMdc));
  }
}
