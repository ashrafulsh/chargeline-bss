package dev.chargeline.platform.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

@FunctionalInterface
public interface NetworkCallers {

  UUID operatorOf(HttpServletRequest request, Jwt token);
}
