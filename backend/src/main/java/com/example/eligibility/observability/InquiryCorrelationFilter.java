package com.example.eligibility.observability;

import com.example.eligibility.domain.model.ids.InquiryId;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Binds an {@code inquiryId} into the MDC for the whole request (Principle II).
 *
 * <p>Principle II requires that logs be "correlated by a run identifier that spans the entire agent
 * loop, including nested sub-agent calls" and that a failure be reconstructible from the trace alone.
 * Neither is possible if each log line stands on its own, so the identifier is established here — at
 * the edge, before any handler runs — rather than threaded through method signatures.
 *
 * <p>Ordered first so that even security rejections and framework errors carry the identifier. A
 * refusal that cannot be correlated to a trace is exactly the record a compliance reviewer will ask
 * for.
 *
 * <p>The identifier is also returned as a response header, so a representative reporting "it broke"
 * can quote something that resolves to a recorded trace without re-running anything.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InquiryCorrelationFilter extends OncePerRequestFilter {

  public static final String MDC_KEY = "inquiryId";
  public static final String HEADER = "X-Inquiry-Id";

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {

    InquiryId inquiryId = InquiryId.generate();
    MDC.put(MDC_KEY, inquiryId.toString());
    response.setHeader(HEADER, inquiryId.toString());
    try {
      chain.doFilter(request, response);
    } finally {
      // Servlet containers pool threads. Leaving the value behind would stamp the next, unrelated
      // request with this inquiry's identifier — which is worse than having none, because it makes a
      // trace look complete when it is actually two requests spliced together.
      MDC.remove(MDC_KEY);
    }
  }
}
