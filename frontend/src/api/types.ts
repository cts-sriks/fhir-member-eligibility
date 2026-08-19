// Hand-written for now; T058 generates these from contracts/rest-api.yaml.

/** The six FR-004 outcomes. Never collapse two of these into one branch. */
export type Outcome =
  | 'NO_MEMBER_MATCH'
  | 'MULTIPLE_MEMBER_MATCH'
  | 'NO_COVERAGE_ON_RECORD'
  | 'COVERAGE_ACTIVE'
  | 'COVERAGE_INACTIVE'
  | 'INDETERMINATE';

/**
 * A money value. `available: false` means the source records no figure — render it as
 * "not available", never as 0 (FR-024). `amount` is a decimal string, not a number, because a float
 * round-trip silently corrupts a currency value.
 */
export interface MonetaryAmount {
  available: boolean;
  amount?: string;
  currency?: string;
  provenance?: 'RECORDED' | 'DERIVED';
}

export interface MemberSummary {
  memberId: string | null;
  familyName: string;
  givenName: string | null;
  birthDate: string;
  gender: string;
}

export interface CoverageDto {
  coverageId: string;
  status: string;
  periodStart: string;
  /** Absent means open-ended, NOT expired. */
  periodEnd: string | null;
  planId: string;
  planName: string;
  groupNumber: string | null;
  subscriberRelationship: string;
  precedence: number;
  network: string;
}

/**
 * Whether the plan covers a service.
 *
 * Three values, and the absence of a Benefit altogether is a fourth state: detail unavailable. That
 * fourth one is the trap — "we hold no benefit line for this" must never be rendered as "your plan does
 * not cover this" (FR-025).
 */
export type CoveredStatus = 'COVERED' | 'NOT_COVERED' | 'UNDETERMINED';

/** Yes, no, or the payer did not say. UNKNOWN must not render as "not required". */
export type Trilean = 'YES' | 'NO' | 'UNKNOWN';

export interface Benefit {
  coverageId: string;
  serviceSystem: string;
  serviceCode: string;
  serviceDisplay: string | null;
  covered: CoveredStatus;
  network: string;
  copay: MonetaryAmount;
  /** A decimal string, or null when the payer states no rate. Null is not 0%. */
  coinsuranceRatePercent: string | null;
  priorAuthorizationRequired: Trilean;
  asOf: string;
}

/**
 * A balance against a plan limit.
 *
 * `remaining` is DERIVED and only meaningful beside `allowed` and `used` — render all three or none
 * (FR-024). `asOf` is per-accumulator and lags `coverageAsOf`: balances are computed overnight, so a
 * deductible does not include this morning's claims (FR-023).
 */
export interface Accumulator {
  type: 'DEDUCTIBLE' | 'OUT_OF_POCKET_MAX';
  scope: 'INDIVIDUAL' | 'FAMILY';
  planYearStart: string;
  planYearEnd: string;
  allowed: MonetaryAmount;
  used: MonetaryAmount;
  remaining: MonetaryAmount;
  asOf: string;
}

export interface SourceRecordRef {
  resourceType: string;
  resourceId: string;
  versionId: string | null;
  retrievedAt: string;
}

export interface Determination {
  inquiryId: string;
  mode: string;
  outcome: Outcome;
  evaluatedDate: string;
  coverageAsOf: string;
  matchedMembers: MemberSummary[];
  coverages: CoverageDto[];
  /** Empty when no service code was asked about, or when no benefit line exists for it. */
  benefits: Benefit[];
  /** Filtered server-side to the plan year containing the service date (FR-027). */
  accumulators: Accumulator[];
  narrative: string | null;
  unavailableReason: string | null;
  references: SourceRecordRef[];
  informationalDisclaimer: string;
}

/**
 * How an Agent Mode inquiry ended.
 *
 * `COMPLETED` and `ABSTAINED` are both successes. An abstention is an answer — the agent judged the data
 * insufficient and said so (FR-013) — and rendering it as an error would present the feature's most
 * important safety behaviour as a fault.
 */
export type TerminalStatus =
  | 'COMPLETED'
  | 'ABSTAINED'
  | 'BUDGET_EXCEEDED'
  | 'SOURCE_UNAVAILABLE'
  | 'REFUSED'
  | 'UNAUTHORIZED'
  | 'FAILED';

/** One model call. Surfaced so token cost is visible rather than hidden. */
export interface Turn {
  occurredAt: string;
  stopReason: string;
  inputTokens: number;
  outputTokens: number;
  cacheReadInputTokens: number;
  elapsedMs: number;
}

export interface Inquiry {
  inquiryId: string;
  mode: string;
  status: TerminalStatus;
  /** Null for a refusal or a failure, where a partial answer is worse than none. */
  answer: string | null;
  refusalCategory: string | null;
  references: SourceRecordRef[];
  turns: Turn[];
  totalTokens: number;
  cacheReadTokens: number;
  informationalDisclaimer: string;
}

/**
 * RFC 9457 problem details, as returned by ProblemHandler.
 *
 * Every field is optional because a proxy or gateway can substitute its own error body — assuming the
 * server's shape and reading through it is how an error page becomes "undefined undefined" on screen.
 */
export interface ProblemDetail {
  type?: string | undefined;
  title?: string | undefined;
  status?: number | undefined;
  detail?: string | undefined;
  instance?: string | undefined;
  inquiryId?: string | undefined;
  missingCriteria?: string[] | undefined;
}

/** Narrow an unknown JSON body to ProblemDetail without asserting a shape we did not verify. */
export function asProblemDetail(value: unknown): ProblemDetail {
  if (typeof value !== 'object' || value === null) return {};
  const v = value as Record<string, unknown>;
  return {
    title: typeof v.title === 'string' ? v.title : undefined,
    detail: typeof v.detail === 'string' ? v.detail : undefined,
    inquiryId: typeof v.inquiryId === 'string' ? v.inquiryId : undefined,
    missingCriteria: Array.isArray(v.missingCriteria)
      ? v.missingCriteria.filter((m): m is string => typeof m === 'string')
      : undefined,
  };
}
