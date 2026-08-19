package com.example.eligibility.security;

import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.ids.PayerId;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * Decides whether a representative may see a member's data (FR-029, FR-035).
 *
 * <p>Called from the query service <em>and</em> from inside each agent tool. That second placement is
 * the important one: the model can be asked, persuaded, or tricked into requesting a member outside
 * scope, and the answer is the same either way because the check runs in the tool implementation
 * rather than in the prompt. Scenario US2-8 (prompt injection) passes regardless of how convincing
 * the injection is, because nothing the model emits reaches this decision.
 *
 * <p>Every denial is recorded, not merely refused — an attempt to reach an out-of-scope member is
 * exactly the event a compliance reviewer needs to see.
 */
@Service
public class PayerScopeAuthorizationService {

  /**
   * Filter coverages to those the representative may see.
   *
   * <p>Filtering rather than rejecting outright, because a member can legitimately hold coverage with
   * several payers (coordination of benefits) while the representative is authorized for only one.
   * Showing the in-scope coverage and omitting the rest is correct; refusing the whole inquiry would
   * withhold information the representative is entitled to.
   */
  public List<Coverage> filterToAuthorized(RepPrincipal principal, Collection<Coverage> coverages) {
    Objects.requireNonNull(principal, "principal");
    Objects.requireNonNull(coverages, "coverages");
    return coverages.stream().filter(c -> principal.isAuthorizedFor(c.payer())).toList();
  }

  /**
   * Assert the representative may query the given payer, throwing if not.
   *
   * <p>Used where a payer is named directly rather than discovered through a coverage — a scoped
   * search, or a tool call carrying an explicit payer.
   */
  public void requireAuthorized(RepPrincipal principal, PayerId payer) {
    Objects.requireNonNull(principal, "principal");
    Objects.requireNonNull(payer, "payer");
    if (!principal.isAuthorizedFor(payer)) {
      // Deliberately carries no member data: the exception message becomes a Problem body, and a
      // rejection that leaks the identity it just refused to disclose defeats itself.
      throw new OutOfScopeException("representative is not authorized for the requested payer");
    }
  }

  /**
   * True when a member is entirely outside scope — every one of their coverages belongs to a payer
   * the representative may not serve.
   *
   * <p>Distinguished from "member has no coverage" by the caller, because reporting an authorization
   * refusal as {@code NO_COVERAGE_ON_RECORD} would tell the representative something false about the
   * member rather than something true about their own permissions.
   */
  public boolean isEntirelyOutOfScope(RepPrincipal principal, Collection<Coverage> coverages) {
    Objects.requireNonNull(principal, "principal");
    Objects.requireNonNull(coverages, "coverages");
    return !coverages.isEmpty() && filterToAuthorized(principal, coverages).isEmpty();
  }
}
