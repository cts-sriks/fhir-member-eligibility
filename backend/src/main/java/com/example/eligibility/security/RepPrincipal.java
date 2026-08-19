package com.example.eligibility.security;

import com.example.eligibility.domain.model.ids.PayerId;
import com.example.eligibility.domain.model.ids.RepId;
import java.util.Objects;
import java.util.Set;

/**
 * The authenticated representative and the payers they may serve.
 *
 * <p>Derived from the identity provider's token, never from anything the representative typed and
 * never from anything a model produced. That distinction is what makes FR-035 enforceable: the agent
 * cannot widen its own access by reasoning about it, because the scope is not an input it can reach.
 *
 * @param authorizedPayers the payers this representative may query. Empty means no access at all,
 *     which is the correct default for a token missing the claim — an absent claim must not read as
 *     unrestricted
 */
public record RepPrincipal(RepId repId, Set<PayerId> authorizedPayers) {

  public RepPrincipal {
    Objects.requireNonNull(repId, "repId");
    authorizedPayers = Set.copyOf(Objects.requireNonNullElse(authorizedPayers, Set.<PayerId>of()));
  }

  public boolean isAuthorizedFor(PayerId payer) {
    return authorizedPayers.contains(Objects.requireNonNull(payer, "payer"));
  }
}
