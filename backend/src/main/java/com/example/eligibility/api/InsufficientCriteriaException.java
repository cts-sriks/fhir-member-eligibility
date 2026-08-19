package com.example.eligibility.api;

import java.util.List;

/**
 * The search criteria cannot identify a member, so no search was executed (FR-008).
 *
 * <p>Carries what is missing. Against a multi-million member population a surname-only match returns
 * a candidate list no representative can act on, so this is a refusal to search rather than a search
 * that happened to be unhelpful.
 */
public class InsufficientCriteriaException extends RuntimeException {

  private static final long serialVersionUID = 1L;
  private final transient List<String> missingCriteria;

  public InsufficientCriteriaException(List<String> missingCriteria) {
    super("search criteria are insufficient to identify a member");
    this.missingCriteria = List.copyOf(missingCriteria);
  }

  public List<String> missingCriteria() {
    return missingCriteria;
  }
}
