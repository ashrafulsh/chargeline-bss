package dev.chargeline.commerce.adapter;

import dev.chargeline.commerce.adapter.generated.ImportResult;
import dev.chargeline.commerce.adapter.generated.NumberReservation;
import dev.chargeline.commerce.adapter.generated.NumberState;
import dev.chargeline.commerce.adapter.generated.NumberWish;
import dev.chargeline.commerce.adapter.generated.PhoneNumberPage;
import dev.chargeline.commerce.adapter.generated.SimCardPage;
import dev.chargeline.commerce.adapter.generated.SimState;
import dev.chargeline.commerce.adapter.generated.StockApi;
import dev.chargeline.commerce.application.Stock;
import dev.chargeline.commerce.application.Stock.Kept;
import dev.chargeline.platform.core.Permission;
import dev.chargeline.platform.core.RequiresPermission;
import dev.chargeline.platform.core.TenantSource;
import dev.chargeline.platform.core.TenantSource.Kind;
import dev.chargeline.platform.web.Caller;
import dev.chargeline.platform.web.Cursors;
import dev.chargeline.platform.web.Idempotent;
import dev.chargeline.platform.web.Problems;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.RestController;

@RestController
@TenantSource(Kind.TOKEN)
class StockController implements StockApi {

  private static final String NUMBERS = "numbers";
  private static final String CARDS = "cards";
  private static final Pattern NUMBER = Pattern.compile("\\+[1-9][0-9]{6,14}");
  private static final Pattern ENDING = Pattern.compile("[0-9]{2,15}");
  private static final int MOST_AT_ONCE = 10;

  private final Stock stock;
  private final Cursors cursors;

  StockController(Stock stock, Cursors cursors) {
    this.stock = stock;
    this.cursors = cursors;
  }

  @Override
  @RequiresPermission(Permission.ORDER_CREATE)
  public ResponseEntity<PhoneNumberPage> listNumbers(
      NumberState state, String pattern, Integer limit, String after) {
    int size = Cursors.size(limit);
    List<Kept> found =
        stock.numbers(
            state == null ? null : state.name(),
            ending(pattern),
            position(NUMBERS, after),
            size + 1);
    PhoneNumberPage page =
        new PhoneNumberPage(found.stream().limit(size).map(LineBodies::number).toList());
    return ResponseEntity.ok(found.size() > size ? page.next(next(NUMBERS, found, size)) : page);
  }

  @Override
  @Idempotent
  @RequiresPermission(Permission.ORDER_CREATE)
  public ResponseEntity<NumberReservation> reserveNumbers(String idempotencyKey, NumberWish wish) {
    if ((wish.getNumber() == null) == (wish.getCount() == null)) {
      throw invalid("Give either number or count.");
    }
    String person = Caller.current().orElseThrow().id();
    if (wish.getNumber() != null) {
      if (!NUMBER.matcher(wish.getNumber()).matches()) {
        throw invalid("A number has a plus sign and 7 to 15 digits.");
      }
      return held(stock.reserve(wish.getNumber(), person));
    }
    if (wish.getCount() < 1 || wish.getCount() > MOST_AT_ONCE) {
      throw invalid("Hold 1 to 10 numbers at a time.");
    }
    return held(stock.reserve(wish.getCount(), person));
  }

  @Override
  @RequiresPermission(Permission.RESOURCE_IMPORT)
  public ResponseEntity<ImportResult> importNumbers(String csv) {
    return ResponseEntity.ok(LineBodies.imported(stock.importNumbers(csv)));
  }

  @Override
  @RequiresPermission(Permission.ORDER_CREATE)
  public ResponseEntity<SimCardPage> listSims(
      SimState state, String pattern, Integer limit, String after) {
    int size = Cursors.size(limit);
    List<Kept> found =
        stock.cards(
            state == null ? null : state.name(), ending(pattern), position(CARDS, after), size + 1);
    SimCardPage page = new SimCardPage(found.stream().limit(size).map(LineBodies::card).toList());
    return ResponseEntity.ok(found.size() > size ? page.next(next(CARDS, found, size)) : page);
  }

  @Override
  @RequiresPermission(Permission.RESOURCE_IMPORT)
  public ResponseEntity<ImportResult> importSims(String csv) {
    return ResponseEntity.ok(LineBodies.imported(stock.importCards(csv)));
  }

  private UUID position(String list, String after) {
    return cursors.read(list, after, 1).stream().findFirst().map(UUID::fromString).orElse(null);
  }

  private String next(String list, List<Kept> found, int size) {
    return cursors.after(list, found.get(size - 1).id().toString());
  }

  private static ResponseEntity<NumberReservation> held(Stock.Held held) {
    return ResponseEntity.status(HttpStatus.CREATED).body(LineBodies.held(held));
  }

  private static String ending(String pattern) {
    if (pattern != null && !ENDING.matcher(pattern).matches()) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "parameter-invalid", "Search with the last 2 to 15 digits.");
    }
    return pattern;
  }

  private static ErrorResponseException invalid(String detail) {
    return Problems.refusal(HttpStatus.BAD_REQUEST, "number.wish-invalid", detail);
  }
}
