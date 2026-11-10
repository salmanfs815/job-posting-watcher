package ca.salmanfs.watcher;

import static com.tngtech.archunit.base.DescribedPredicate.alwaysTrue;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Enforces the ports-and-adapters layering. */
@AnalyzeClasses(
    packages = "ca.salmanfs.watcher",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  private static final String ROOT = "ca.salmanfs.watcher";

  @ArchTest
  static final ArchRule domainDependsOnNothingElse =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".domain..")
          .should()
          .dependOnClassesThat()
          .resideOutsideOfPackages(ROOT + ".domain..", "java..")
          .because("the domain is plain Java: no framework, no I/O");

  @ArchTest
  static final ArchRule applicationDependsOnlyOnDomain =
      noClasses()
          .that()
          .resideInAPackage(ROOT + ".application..")
          .should()
          .dependOnClassesThat()
          .resideOutsideOfPackages(
              ROOT + ".application..", ROOT + ".domain..", "java..", "org.slf4j..")
          .because("use cases talk to the outside world only through ports");

  @ArchTest
  static final ArchRule adaptersAreIndependent =
      slices()
          .matching(ROOT + ".adapters.(*).(*)..")
          .namingSlices("$1.$2")
          .should()
          .notDependOnEachOther()
          // Shared HTTP, JSON and HTML helpers for the board clients are not an adapter.
          .ignoreDependency(alwaysTrue(), resideInAPackage(ROOT + ".adapters.sources.support.."))
          .because("each adapter implements one port and can be replaced on its own");

  @ArchTest
  static final ArchRule nothingButConfigDependsOnAdapters =
      noClasses()
          .that()
          .resideInAnyPackage(ROOT + ".domain..", ROOT + ".application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(ROOT + ".adapters..", ROOT + ".config..");

  @ArchTest
  static final ArchRule noJpa =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("jakarta.persistence..", "org.hibernate.orm..")
          .because("persistence uses explicit SQL through JdbcClient");
}
