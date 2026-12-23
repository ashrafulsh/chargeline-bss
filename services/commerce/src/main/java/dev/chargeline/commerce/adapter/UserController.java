package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.CreatedUser;
import dev.chargeline.commerce.adapter.generated.NewUser;
import dev.chargeline.commerce.adapter.generated.StaffRole;
import dev.chargeline.commerce.adapter.generated.User;
import dev.chargeline.commerce.adapter.generated.UserChange;
import dev.chargeline.commerce.adapter.generated.UserPage;
import dev.chargeline.commerce.adapter.generated.UserWithRoles;
import dev.chargeline.commerce.adapter.generated.UsersApi;
import dev.chargeline.commerce.application.StaffList;
import dev.chargeline.commerce.application.StaffLogins;
import dev.chargeline.commerce.domain.StaffMember;
import dev.chargeline.commerce.domain.UserRefused;
import dev.chargeline.commerce.domain.UserRefused.Reason;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class UserController implements UsersApi {

  private final StaffList staff;

  UserController(StaffList staff) {
    this.staff = staff;
  }

  @Override
  @RequiresPermission(Permission.USER_MANAGE)
  public ResponseEntity<UserPage> listUsers(Integer limit, Integer after) {
    StaffLogins.Page page = staff.page(after, limit);
    UserPage answer =
        new UserPage(
            page.entries().stream().map(entry -> user(entry.login(), entry.enabled())).toList());
    return ResponseEntity.ok(page.more() ? answer.next(after + limit) : answer);
  }

  @Override
  @RequiresPermission(Permission.USER_MANAGE)
  public ResponseEntity<UserWithRoles> readUser(UUID id) {
    return ResponseEntity.ok(withRoles(staff.read(id)));
  }

  @Override
  @RequiresPermission(Permission.USER_MANAGE)
  public ResponseEntity<CreatedUser> createUser(NewUser user) {
    StaffList.Hired hired =
        staff.hire(
            caller(),
            StaffMember.hire(
                user.getUsername(),
                user.getFirstName(),
                user.getLastName(),
                names(user.getRoles())));
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(new CreatedUser(hired.id(), hired.password()));
  }

  @Override
  @RequiresPermission(Permission.USER_MANAGE)
  public ResponseEntity<UserWithRoles> changeUser(UUID id, UserChange change) {
    return ResponseEntity.ok(
        withRoles(staff.change(caller(), id, change.getEnabled(), names(change.getRoles()))));
  }

  private static UUID caller() {
    return UUID.fromString(SecurityContextHolder.getContext().getAuthentication().getName());
  }

  private static Set<String> names(List<StaffRole> roles) {
    if (roles == null) {
      return null;
    }
    if (roles.size() > StaffRole.values().length) {
      throw new UserRefused(Reason.INVALID, "Name every role once.");
    }
    return roles.stream().map(StaffRole::getValue).collect(Collectors.toUnmodifiableSet());
  }

  private static UserWithRoles withRoles(StaffMember member) {
    return new UserWithRoles(
        user(member.login(), member.enabled()),
        member.roles().stream().sorted().map(StaffRole::fromValue).toList());
  }

  private static User user(StaffMember.Login login, boolean enabled) {
    return new User(login.id(), login.username(), login.firstName(), login.lastName(), enabled);
  }
}
