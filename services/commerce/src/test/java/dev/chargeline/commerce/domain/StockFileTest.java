package dev.chargeline.commerce.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.chargeline.commerce.domain.LineRefused.Reason;
import dev.chargeline.commerce.domain.StockFile.Card;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StockFileTest {

  @Test
  void numbersAndCardsAreReadAlsoFromAFileOfASpreadsheet() {
    assertThat(StockFile.numbers("number\n+9995550100\n+9995550101\n"))
        .containsExactly("+9995550100", "+9995550101");
    assertThat(StockFile.numbers("\uFEFFnumber\r\n+9995550100\r\n\r\n"))
        .containsExactly("+9995550100");
    assertThat(StockFile.cards("iccid,supi\n899990000000000001,imsi-999700000000001"))
        .containsExactly(new Card("899990000000000001", "imsi-999700000000001"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "+999555O100",
        "9995550100",
        "+099955501",
        "+123456",
        "+1234567890123456",
        "+99955501 0",
        "+9995550100,x"
      })
  void aNumberIsWrittenInternationally(String number) {
    assertThat(faults(() -> StockFile.numbers("number\n+9995550199\n" + number)))
        .containsExactly("number.invalid /3");
  }

  @Test
  void aCardThatStandsInTheFileTwiceIsNamedOnce() {
    assertThat(
            faults(
                () ->
                    StockFile.cards(
                        """
                        iccid,supi
                        899990000000000001,imsi-999700000000001
                        899990000000000001,imsi-999700000000001
                        """)))
        .containsExactly("iccid.twice /3");
  }

  @Test
  void theShortestAndTheLongestNumber() {
    assertThat(StockFile.numbers("number\n+1234567\n+123456789012345")).hasSize(2);
  }

  @Test
  void everyWrongLineIsNamed() {
    assertThat(
            faults(
                () ->
                    StockFile.cards(
                        """
                        iccid,supi
                        89999000000000000,imsi-999700000000001
                        899990000000000001,999700000000002
                        899990000000000002
                        899990000000000003,imsi-99970000000000A
                        899990000000000004,imsi-999700000000004,x
                        12345678901234567890,imsi-999700000000005
                        123456789012345678901,imsi-999700000000006
                        """)))
        .containsExactly(
            "iccid.invalid /2",
            "supi.invalid /3",
            "supi.invalid /4",
            "supi.invalid /5",
            "supi.invalid /6",
            "iccid.invalid /8");
  }

  @Test
  void nothingStandsTwiceInOneFile() {
    assertThat(faults(() -> StockFile.numbers("number\n+9995550100\n+9995550100")))
        .containsExactly("number.twice /3");
    assertThat(
            faults(
                () ->
                    StockFile.cards(
                        """
                        iccid,supi
                        899990000000000001,imsi-999700000000001
                        899990000000000001,imsi-999700000000002
                        899990000000000003,imsi-999700000000001
                        """)))
        .containsExactly("iccid.twice /3", "supi.twice /4");
  }

  @Test
  void theFirstLineNamesTheColumns() {
    assertThat(faults(() -> StockFile.numbers("+9995550100"))).containsExactly("header.wrong /1");
    assertThat(faults(() -> StockFile.cards("supi,iccid\n"))).containsExactly("header.wrong /1");
    assertThat(faults(() -> StockFile.numbers(""))).containsExactly("header.wrong /1");
    assertThat(faults(() -> StockFile.numbers("number\n"))).containsExactly("lines.none /2");
  }

  @Test
  void aFileHasAtMostTenThousandLinesAndNamesAHundredFaults() {
    assertThat(StockFile.numbers(file(10_000))).hasSize(10_000);
    assertThat(faults(() -> StockFile.numbers(file(10_001))))
        .containsExactly("lines.too-many /10002");
    assertThat(faults(() -> StockFile.numbers("number\n" + "x\n".repeat(101)))).hasSize(100);
  }

  private static String file(int lines) {
    return IntStream.range(0, lines)
        .mapToObj(place -> "+99955%05d".formatted(place))
        .collect(Collectors.joining("\n", "number\n", "\n"));
  }

  private static List<String> faults(Runnable reading) {
    LineRefused refused = catchThrowableOfType(LineRefused.class, reading::run);
    assertThat(refused.reason()).isEqualTo(Reason.IMPORT_INVALID);
    return refused.faults().stream().map(fault -> fault.code() + " " + fault.pointer()).toList();
  }
}
