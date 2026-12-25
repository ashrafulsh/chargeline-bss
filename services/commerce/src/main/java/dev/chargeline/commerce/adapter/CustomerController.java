package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.Account;
import dev.chargeline.commerce.adapter.generated.AccountChange;
import dev.chargeline.commerce.adapter.generated.Customer;
import dev.chargeline.commerce.adapter.generated.CustomerChange;
import dev.chargeline.commerce.adapter.generated.CustomerKind;
import dev.chargeline.commerce.adapter.generated.CustomerLookup;
import dev.chargeline.commerce.adapter.generated.CustomerMatches;
import dev.chargeline.commerce.adapter.generated.CustomerPage;
import dev.chargeline.commerce.adapter.generated.CustomersApi;
import dev.chargeline.commerce.adapter.generated.Erasure;
import dev.chargeline.commerce.adapter.generated.NewAccount;
import dev.chargeline.commerce.adapter.generated.NewContact;
import dev.chargeline.commerce.adapter.generated.NewCustomer;
import dev.chargeline.commerce.adapter.generated.Reveal;
import dev.chargeline.commerce.adapter.generated.Revealed;
import dev.chargeline.commerce.application.Accounts;
import dev.chargeline.commerce.application.CustomerView;
import dev.chargeline.commerce.application.Customers;
import dev.chargeline.commerce.domain.BillingAccount;
import dev.chargeline.commerce.domain.CustomerRefused;
import dev.chargeline.commerce.domain.CustomerRefused.Reason;
import dev.chargeline.commerce.domain.PrivateField;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.EntityTags;
import dev.chargeline.platform.web.Idempotent;
import dev.chargeline.platform.web.Permissions;
import dev.chargeline.platform.web.Problems;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class CustomerController implements CustomersApi {

  private static final String BY_NAME = "customers";
  private static final String BY_NUMBER = "customers by number";
  private static final String CUSTOMER_ROLE = "customer";
  private static final int LONGEST_SEARCH = 120;

  private final Customers customers;
  private final Accounts accounts;
  private final Cursors cursors;
  private final Permissions permissions;
  private final Clock clock;

  CustomerController(
      Customers customers,
      Accounts accounts,
      Cursors cursors,
      Permissions permissions,
      Clock clock) {
    this.customers = customers;
    this.accounts = accounts;
    this.cursors = cursors;
    this.permissions = permissions;
    this.clock = clock;
  }

  @Override
  @RequiresPermission(Permission.CUSTOMER_READ)
  public ResponseEntity<CustomerPage> listCustomers(
      String q, CustomerKind kind, Integer limit, String after) {
    int size = Cursors.size(limit);
    String beginning = q == null ? "" : q;
    if ("".equals(q) || beginning.length() > LONGEST_SEARCH) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "parameter-invalid", "Search with 1 to 120 characters.");
    }
    String list = Customers.isNumber(beginning) ? BY_NUMBER : BY_NAME;
    UUID last =
        cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
    List<Customers.Listed> found =
        customers.page(beginning, kind == null ? null : kind.name(), last, size + 1);
    CustomerPage page =
        new CustomerPage(found.stream().limit(size).map(CustomerBodies::listed).toList());
    return ResponseEntity.ok(
        found.size() > size
            ? page.next(cursors.after(list, found.get(size - 1).mark().toString()))
            : page);
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.CUSTOMER_WRITE)
  public ResponseEntity<Customer> createCustomer(String idempotencyKey, NewCustomer wanted) {
    return answer(
        HttpStatus.CREATED,
        customers.create(CustomerBodies.read(wanted), this::requireACreditRight));
  }

  @Override
  @RequiresPermission(Permission.CUSTOMER_READ)
  public ResponseEntity<CustomerMatches> lookUpCustomer(CustomerLookup lookup) {
    return ResponseEntity.ok(
        new CustomerMatches(CustomerBodies.matches(customers.withEmail(lookup.getEmail()))));
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_READ, partToo = true)
  public ResponseEntity<Customer> readCustomer(UUID id) {
    refuseSomebodyElse(id);
    return answer(HttpStatus.OK, customers.customer(id));
  }

  @Override
  @RequiresPermission(Permission.CUSTOMER_WRITE)
  public ResponseEntity<Customer> changeCustomer(UUID id, CustomerChange change, String ifMatch) {
    long version = EntityTags.version(ifMatch);
    return answer(HttpStatus.OK, customers.change(id, version, CustomerBodies.read(change)));
  }

  @Override
  @Idempotent
  @RequiresPermission(value = Permission.CUSTOMER_WRITE, partToo = true)
  public ResponseEntity<Customer> addContact(UUID id, String idempotencyKey, NewContact contact) {
    refuseSomebodyElse(id);
    return answer(HttpStatus.CREATED, customers.addContact(id, CustomerBodies.read(contact)));
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_WRITE, partToo = true)
  public ResponseEntity<Void> deleteContact(UUID id, UUID contact) {
    refuseSomebodyElse(id);
    customers.deleteContact(id, contact);
    return ResponseEntity.noContent().build();
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_WRITE, partToo = true)
  public ResponseEntity<Customer> makeContactPrimary(UUID id, UUID contact) {
    refuseSomebodyElse(id);
    return answer(HttpStatus.OK, customers.makePrimary(id, contact));
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_REVEAL_SENSITIVE, partToo = true)
  public ResponseEntity<Revealed> revealField(UUID id, Reveal reveal) {
    refuseSomebodyElse(id);
    return ResponseEntity.ok(
        new Revealed(
            customers.reveal(
                id,
                PrivateField.valueOf(reveal.getField().name()),
                reveal.getContactId(),
                reveal.getReason().name(),
                caller().id())));
  }

  @Override
  @RequiresPermission(Permission.CUSTOMER_ERASE)
  public ResponseEntity<Void> eraseCustomer(UUID id, Erasure erasure) {
    customers.erase(id, erasure.getDisplayName(), erasure.getReason().name());
    return ResponseEntity.accepted().build();
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.CUSTOMER_WRITE)
  public ResponseEntity<Account> openAccount(UUID id, String idempotencyKey, NewAccount wanted) {
    return answer(
        HttpStatus.CREATED,
        accounts.open(id, CustomerBodies.read(wanted), this::requireACreditRight));
  }

  @Override
  @RequiresPermission(value = Permission.CUSTOMER_READ, partToo = true)
  public ResponseEntity<Account> readAccount(UUID id) {
    BillingAccount account = accounts.account(id);
    refuseSomebodyElse(account.customerId());
    return answer(HttpStatus.OK, account);
  }

  @Override
  @RequiresPermission(Permission.CUSTOMER_WRITE)
  public ResponseEntity<Account> changeAccount(UUID id, AccountChange change, String ifMatch) {
    long version = EntityTags.version(ifMatch);
    return answer(
        HttpStatus.OK,
        accounts.change(id, version, CustomerBodies.read(change), this::requireACreditRight));
  }

  private void requireACreditRight() {
    permissions.require(Permission.ORDER_CREDIT_RELEASE);
  }

  private static void refuseSomebodyElse(UUID customer) {
    Caller caller = caller();
    if (CUSTOMER_ROLE.equals(caller.role()) && !customer.toString().equals(caller.customer())) {
      throw new CustomerRefused(Reason.UNKNOWN);
    }
  }

  private static Caller caller() {
    return Caller.current().orElseThrow();
  }

  private ResponseEntity<Customer> answer(HttpStatus status, CustomerView customer) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(customer.version()))
        .body(CustomerBodies.customer(customer, clock.instant()));
  }

  private ResponseEntity<Account> answer(HttpStatus status, BillingAccount account) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(account.version()))
        .body(CustomerBodies.account(account, clock.instant()));
  }
}
