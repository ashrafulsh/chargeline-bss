package dev.chargeline.gateway.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import java.text.ParseException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

class AuthControllerTest {

  private final Operators operators = mock();
  private final AuthController controller = new AuthController(mock(), operators);

  @Test
  void personOfNoOperatorIsNamedWithoutAskingForOne() throws ParseException {
    OidcUser user = mock();
    when(user.getSubject()).thenReturn("1");
    when(user.getFullName()).thenReturn("Pia Platform");
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder().claim("roles", List.of("platform-admin")).build();

    AuthController.Person person =
        controller.me(user, "Bearer " + new PlainJWT(claims).serialize(), mock());

    assertThat(person.tenant()).isNull();
    assertThat(person.roles()).containsExactly("platform-admin");
    assertThat(person.permissions()).isNotEmpty();
    verify(operators, never()).of(any(), any());
  }
}
