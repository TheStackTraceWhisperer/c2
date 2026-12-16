package catalyst.client.desktop;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * Enforces module and layer isolation for {@code catalyst.client.desktop}:
 * prevents coupling to server internals and keeps desktop packages free of cycles.
 */
@AnalyzeClasses(
        packages = "catalyst.client.desktop",
        importOptions = ImportOption.DoNotIncludeTests.class
)
public class ClientDesktopArchitectureTest {

    @ArchTest
    static final ArchRule desktop_client_must_not_depend_on_server_runtime =
            noClasses().should().dependOnClassesThat().resideInAnyPackage(
                    "catalyst.server..",
                    "catalyst.operator..",
                    "catalyst.data.."
            );

    @ArchTest
    static final ArchRule desktop_packages_must_be_free_of_cycles =
            SlicesRuleDefinition.slices().matching("catalyst.client.desktop.(**)").should().beFreeOfCycles();
}
