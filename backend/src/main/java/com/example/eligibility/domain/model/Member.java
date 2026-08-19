package com.example.eligibility.domain.model;

import com.example.eligibility.domain.model.ids.MemberId;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * The individual whose coverage is being verified.
 *
 * <p>Identifying attributes only. No clinical information appears here and none is retrieved:
 * eligibility does not need it, and HIPAA minimum-necessary says not to ask for it.
 *
 * @param memberId absent for a dependent with no identifier of their own, reachable only through the
 *     subscriber
 */
public record Member(
    Optional<MemberId> memberId,
    PersonName name,
    LocalDate birthDate,
    AdministrativeGender gender,
    Optional<MemberId> subscriberId) {

  public Member {
    Objects.requireNonNull(memberId, "memberId");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(birthDate, "birthDate");
    Objects.requireNonNull(gender, "gender");
    Objects.requireNonNull(subscriberId, "subscriberId");
    if (birthDate.isAfter(LocalDate.now())) {
      throw new IllegalArgumentException("birthDate must not be in the future");
    }
  }

  @Override
  public String toString() {
    // PHI. The redacting appender is a backstop; never producing the string is the actual control.
    return "Member[redacted]";
  }
}
