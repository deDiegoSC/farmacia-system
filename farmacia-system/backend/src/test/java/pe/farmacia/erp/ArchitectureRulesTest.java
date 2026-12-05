package pe.farmacia.erp;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*;

class ArchitectureRulesTest {

    private static final JavaClasses MAIN_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("pe.farmacia.erp");

    @Test
    void restControllersMustResideInModulesPackageAndHaveRequestMapping() {
        classes().that().areAnnotatedWith(RestController.class)
                .should().resideInAPackage("..modules..")
                .andShould().beAnnotatedWith(RequestMapping.class)
                .check(MAIN_CLASSES);
    }

    @Test
    void transactionalServiceControllersMustNotAccessJdbcClientDirectly() {
        noClasses().that().haveSimpleNameEndingWith("Controller")
                .and().doNotHaveSimpleName("ReportController")
                .and().doNotHaveSimpleName("ThirdPartyController")
                .should().dependOnClassesThat().areAssignableTo(JdbcClient.class)
                .check(MAIN_CLASSES);
    }

    @Test
    void moneyAndTaxCalculatorMustNotUseDoubleOrFloat() {
        noFields().that().areDeclaredIn(MoneyAndTaxCalculator.class)
                .should().haveRawType(double.class)
                .orShould().haveRawType(float.class)
                .check(MAIN_CLASSES);

        noMethods().that().areDeclaredIn(MoneyAndTaxCalculator.class)
                .should().haveRawReturnType(double.class)
                .orShould().haveRawReturnType(float.class)
                .check(MAIN_CLASSES);
    }
}
