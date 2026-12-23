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
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.EntityTags;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class UserController implements UsersApi {

  private static final String LIST = "users";

  private final StaffList staff;
  private final Cursors cursors;

  UserController(StaffList staff, Cursors cursors) {
    this.staff = staff;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(Permission.USER_MANAGE)
  public ResponseEntity<UserPage> listUsers(Integer limit, String after) {
    int size = Cursors.size(limit);
    int first = cursors.read(LIST, after, 1).stream().mapToInt(Integer::parseInt).sum();
    StaffLogins.Page page = staff.page(first, size);
    UserPage answer =
        new UserPage(
            page.entries().stream().map(entry -> user(entry.login(), entry.enabled())).toList());
    return ResponseEntity.ok(
        page.more() ? answer.next(cursors.after(LIST, String.valueOf(first + size))) : answer);
  }

  @Override
  @RequiresPermission(Permission.USER_MANAGE)
  public ResponseEntity<UserWithRoles> readUser(UUID id) {
    return withRoles(staff.read(id));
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
  public ResponseEntity<UserWithRoles> changeUser(UUID id, UserChange change, String ifMatch) {
    return withRoles(
        staff.change(
            caller(),
            id,
            read -> EntityTags.require(ifMatch, tag(read)),
            new StaffMember.Change(
                change.getFirstName(),
                change.getLastName(),
                change.getEnabled(),
                names(change.getRoles()))));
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

  private static ResponseEntity<UserWithRoles> withRoles(StaffMember member) {
    return ResponseEntity.ok()
        .eTag(tag(member))
        .body(
            new UserWithRoles(
                version(member),
                user(member.login(), member.enabled()),
                member.roles().stream().sorted().map(StaffRole::fromValue).toList()));
  }

  private static String tag(StaffMember member) {
    return '"' + version(member) + '"';
  }

  private static String version(StaffMember member) {
    String state =
        String.join(
            "\n",
            member.login().firstName(),
            member.login().lastName(),
            member.enabled() + " " + new TreeSet<>(member.roles()));
    return UUID.nameUUIDFromBytes(state.getBytes(StandardCharsets.UTF_8)).toString();
  }

  private static User user(StaffMember.Login login, boolean enabled) {
    return new User(login.id(), login.username(), login.firstName(), login.lastName(), enabled);
  }
}
