package com.example.eligibility.domain.model;

import java.util.Objects;
import java.util.Optional;

/** The service a benefit question concerns. */
public record Service(ServiceCode code, Optional<String> display) {
  public Service {
    Objects.requireNonNull(code, "code");
    Objects.requireNonNull(display, "display");
  }

  public static Service of(ServiceCode code) {
    return new Service(code, Optional.empty());
  }
}
