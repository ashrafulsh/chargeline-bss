package dev.chargeline.platform.test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.util.Map;
import org.junit.jupiter.api.Test;

public abstract class LayerRules {

  private static final JavaClasses PRODUCT_CLASSES =
      new ClassFileImporter()
          .withImportOption(new ImportOption.DoNotIncludeTests())
          .withImportOption(location -> !location.contains("platform-test"))
          .importPackages("dev.chargeline");

  private static final Map<String, String> WITHOUT_AN_ENTRY =
      Map.ofEntries(
          Map.entry(
              "dev.chargeline.charging.adapter.NchfController.create",
              "every report of the network is kept with its answer, and every movement has an entry"),
          Map.entry(
              "dev.chargeline.charging.adapter.NchfController.update",
              "every report of the network is kept with its answer, and every movement has an entry"),
          Map.entry(
              "dev.chargeline.charging.adapter.NchfController.release",
              "every report of the network is kept with its answer, and every movement has an entry"),
          Map.entry(
              "dev.chargeline.gateway.adapter.BackChannel.end",
              "Keycloak keeps its own record of every logout"),
          Map.entry(
              "dev.chargeline.commerce.adapter.CustomerController.lookUpCustomer",
              "reads, and is a POST only to keep the address out of the URL"),
          Map.entry(
              "dev.chargeline.commerce.adapter.StockController.reserveNumbers",
              "holds free numbers for 30 minutes, which end by themselves"),
          Map.entry(
              "dev.chargeline.platform.web.ErrorPage.problem",
              "shows the problem of a request that has already ended"),
          Map.entry(
              "dev.chargeline.sandbox.adapter.NetworkController.command",
              "plays a system outside of Chargeline, which keeps no audit trail of ours"),
          Map.entry(
              "dev.chargeline.sandbox.adapter.NotifyController.hear",
              "plays a system outside of Chargeline, which keeps no audit trail of ours"),
          Map.entry(
              "dev.chargeline.platform.web.TestClock$Controller.move",
              "moves the invented time of the demo and changes no data"),
          Map.entry(
              "dev.chargeline.sandbox.adapter.MessageController.deliver",
              "plays a system outside of Chargeline, which keeps no audit trail of ours"),
          Map.entry(
              "dev.chargeline.commerce.adapter.NotificationController.previewTemplate",
              "shows a text that is not saved, and changes no data"));

  @Test
  void domainStaysFrameworkFree() {
    ArchitectureRules.domainStaysFrameworkFree().check(PRODUCT_CLASSES);
  }

  @Test
  void innerLayersIgnoreAdapters() {
    ArchitectureRules.innerLayersIgnoreAdapters().check(PRODUCT_CLASSES);
  }

  @Test
  void domainHasNoFloatingPoint() {
    ArchitectureRules.domainHasNoFloatingPoint().check(PRODUCT_CLASSES);
  }

  @Test
  void onlyTheMessagingLibraryTalksToBrokers() {
    ArchitectureRules.onlyTheMessagingLibraryTalksToBrokers().check(PRODUCT_CLASSES);
  }

  @Test
  void everyEntryHasTenantSource() {
    ArchitectureRules.everyEntryHasTenantSource().check(PRODUCT_CLASSES);
  }

  @Test
  void everyWriteIsAudited() {
    ArchitectureRules.everyWriteIsAudited(WITHOUT_AN_ENTRY.keySet()).check(PRODUCT_CLASSES);
  }

  @Test
  void everyEndpointIsGuarded() {
    ArchitectureRules.everyEndpointIsGuarded().check(PRODUCT_CLASSES);
  }
}
