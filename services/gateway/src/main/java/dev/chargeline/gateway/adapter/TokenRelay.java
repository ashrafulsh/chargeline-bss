package dev.chargeline.gateway.adapter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

final class TokenRelay extends OncePerRequestFilter {

  private static final Set<String> KEPT_HERE =
      Set.of("authorization", "cookie", BrowserSecurity.CSRF_HEADER.toLowerCase(Locale.ROOT));

  private final AccessTokens tokens;
  private final HandlerExceptionResolver problems;

  TokenRelay(AccessTokens tokens, HandlerExceptionResolver problems) {
    this.tokens = tokens;
    this.problems = problems;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return BrowserSecurity.OPEN.contains(request.getRequestURI());
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Authentication person = SecurityContextHolder.getContext().getAuthentication();
    if (!(person instanceof OAuth2AuthenticationToken)) {
      chain.doFilter(request, response);
      return;
    }
    String token;
    try {
      token = tokens.current(request, response, person);
    } catch (ErrorResponseException refused) {
      problems.resolveException(request, response, null, refused);
      return;
    }
    chain.doFilter(new WithToken(request, "Bearer " + token), response);
  }

  private static final class WithToken extends HttpServletRequestWrapper {

    private final String authorization;

    WithToken(HttpServletRequest request, String authorization) {
      super(request);
      this.authorization = authorization;
    }

    @Override
    public String getHeader(String name) {
      if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)) {
        return authorization;
      }
      return isKeptHere(name) ? null : super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
      if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name)) {
        return Collections.enumeration(List.of(authorization));
      }
      return isKeptHere(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
      List<String> names =
          new java.util.ArrayList<>(
              Collections.list(super.getHeaderNames()).stream()
                  .filter(name -> !isKeptHere(name))
                  .toList());
      names.add(HttpHeaders.AUTHORIZATION);
      return Collections.enumeration(names);
    }

    private static boolean isKeptHere(String name) {
      return KEPT_HERE.contains(name.toLowerCase(Locale.ROOT));
    }
  }
}
