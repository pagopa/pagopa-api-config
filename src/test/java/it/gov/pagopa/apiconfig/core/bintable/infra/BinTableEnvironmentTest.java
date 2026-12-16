package it.gov.pagopa.apiconfig.core.bintable.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class BinTableEnvironmentTest {

  @Test
  void parseIsCaseInsensitive() {
    assertEquals(Optional.of(BinTableEnvironment.PROD), BinTableEnvironment.parse("prod"));
    assertEquals(Optional.of(BinTableEnvironment.UAT), BinTableEnvironment.parse(" UAT "));
    assertEquals(Optional.of(BinTableEnvironment.DEV), BinTableEnvironment.parse("Dev"));
  }

  @Test
  void unknownOrBlankValuesAreNotAnEnvironment() {
    // "azure" is the default of the ENV property of the application outside the helm deployments.
    assertEquals(Optional.empty(), BinTableEnvironment.parse("azure"));
    assertEquals(Optional.empty(), BinTableEnvironment.parse(""));
    assertEquals(Optional.empty(), BinTableEnvironment.parse(null));
  }

  @Test
  void tableNameEncodesTheEnvironment() {
    assertEquals("pagopadweuafmsaissuerrangetable", BinTableEnvironment.DEV.tableName());
    assertEquals("pagopauweuafmsaissuerrangetable", BinTableEnvironment.UAT.tableName());
    assertEquals("pagopapweuafmsaissuerrangetable", BinTableEnvironment.PROD.tableName());
  }
}
