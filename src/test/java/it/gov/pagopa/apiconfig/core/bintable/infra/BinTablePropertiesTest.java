package it.gov.pagopa.apiconfig.core.bintable.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class BinTablePropertiesTest {

  private static final String CONNECTION_STRING =
      "DefaultEndpointsProtocol=https;AccountName=pagopaduafm;AccountKey=NOT-A-REAL-KEY;EndpointSuffix=core.windows.net";

  @Test
  void isConfiguredOnlyWithAKnownEnvironmentAndAConnectionString() {
    assertTrue(new BinTableProperties("uat", CONNECTION_STRING).isConfigured());
    assertFalse(new BinTableProperties("uat", "").isConfigured());
    assertFalse(new BinTableProperties("", CONNECTION_STRING).isConfigured());
    assertFalse(new BinTableProperties("azure", CONNECTION_STRING).isConfigured());
    assertFalse(new BinTableProperties(null, null).isConfigured());
  }

  @Test
  void environmentIsParsedFromTheConfiguredText() {
    assertEquals(Optional.of(BinTableEnvironment.UAT), new BinTableProperties("uat", "x").environment());
  }

  @Test
  void storageAccountIsTheAccountNameAndNeverTheKey() {
    BinTableProperties properties = new BinTableProperties("dev", CONNECTION_STRING);

    assertEquals("pagopaduafm", properties.storageAccount());
    assertFalse(properties.storageAccount().contains("NOT-A-REAL-KEY"));
  }

  @Test
  void storageAccountIsUnknownWhenTheConnectionStringHasNoAccountName() {
    assertEquals("unknown", new BinTableProperties("dev", "UseDevelopmentStorage=true").storageAccount());
    assertEquals("unknown", new BinTableProperties("dev", "").storageAccount());
  }

  @Test
  void toStringNeverContainsTheConnectionString() {
    assertFalse(new BinTableProperties("dev", CONNECTION_STRING).toString().contains("NOT-A-REAL-KEY"));
  }

  @Test
  void backupContainerDefaultsToBinTableBackups() {
    assertEquals("bin-table-backups", new BinTableProperties("uat", CONNECTION_STRING).backupContainer());
  }

  @Test
  void backupContainerCanBeConfiguredAndBlankMeansDefault() {
    assertEquals("other", new BinTableProperties("uat", CONNECTION_STRING, "other").backupContainer());
    assertEquals("bin-table-backups", new BinTableProperties("uat", CONNECTION_STRING, " ").backupContainer());
    assertEquals("bin-table-backups", new BinTableProperties("uat", CONNECTION_STRING, null).backupContainer());
  }
}
