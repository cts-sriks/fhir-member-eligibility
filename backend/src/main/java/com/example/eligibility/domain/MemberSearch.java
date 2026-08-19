package com.example.eligibility.domain;

import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.domain.model.ids.PayerId;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * Identifying criteria for a member lookup.
 *
 * <p>{@link #isSufficient()} encodes FR-008. The rule is deliberately strict: against a multi-million
 * member population a surname-only match returns a candidate list no representative can act on, so an
 * underspecified search is refused rather than attempted.
 */
public record MemberSearch(
    Optional<MemberId> memberId,
    Optional<PersonName> name,
    Optional<LocalDate> birthDate,
    Optional<PayerId> payerId) {

  public MemberSearch {
    Objects.requireNonNull(memberId, "memberId");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(birthDate, "birthDate");
    Objects.requireNonNull(payerId, "payerId");
  }

  /** A member identifier, or a family name together with a date of birth. Nothing else will do. */
  public boolean isSufficient() {
    return memberId.isPresent() || (name.isPresent() && birthDate.isPresent());
  }

  /** What the caller must add. Empty when {@link #isSufficient()} is true. */
  public java.util.List<String> missingCriteria() {
    if (isSufficient()) {
      return java.util.List.of();
    }
    if (name.isPresent()) {
      return java.util.List.of("birthDate");
    }
    if (birthDate.isPresent()) {
      return java.util.List.of("familyName");
    }
    return java.util.List.of("memberId", "or familyName and birthDate");
  }
}
