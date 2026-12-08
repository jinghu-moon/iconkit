package com.iconkit.picker;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.regex.Pattern;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.result.UnresolvedDependencyResult;

public final class IconKitPickerPlugin implements Plugin<Project> {
    private static final String GROUP = "io.github.jinghu-moon";
    private static final Pattern PACK = Pattern.compile(
        "iconkit-(tabler-(outline|filled)|custom|lucide|phosphor-(thin|light|regular|bold|fill|duotone)"
            + "|lobe-icons|devicon|thesvg|flag-icons-(4x3|1x1))"
    );

    @Override
    public void apply(Project project) {
        project.getTasks().register("iconkitPicker", task -> {
            task.setGroup("iconkit");
            task.setDescription("Opens a browser to select the icons resolved by this module.");
            task.notCompatibleWithConfigurationCache("Resolves the selected app runtime classpath at launch");
            task.doLast(ignored -> {
                var providers = project.getProviders();
                var configurationName = providers.gradleProperty("iconkitPickerConfiguration")
                    .getOrElse("releaseRuntimeClasspath");
                var configuration = project.getConfigurations().findByName(configurationName);
                if (configuration == null || !configuration.isCanBeResolved()) {
                    throw new GradleException("Unavailable IconKit Picker configuration " + configurationName);
                }
                var resolution = configuration.getIncoming().getResolutionResult();
                for (var dependency : resolution.getAllDependencies()) {
                    if (dependency instanceof UnresolvedDependencyResult unresolved) {
                        throw new GradleException("Could not resolve " + unresolved.getAttempted()
                            + " in " + configurationName, unresolved.getFailure());
                    }
                }
                var packs = resolution.getAllComponents().stream()
                    .map(component -> component.getId())
                    .filter(ModuleComponentIdentifier.class::isInstance)
                    .map(ModuleComponentIdentifier.class::cast)
                    .filter(module -> GROUP.equals(module.getGroup()) && PACK.matcher(module.getModule()).matches())
                    .map(module -> new PickerServer.Pack(module.getGroup(), module.getModule(), module.getVersion()))
                    .distinct()
                    .sorted(Comparator.comparing(PickerServer.Pack::artifact))
                    .toList();
                Path local = providers.gradleProperty("iconkitPickerCatalogDir")
                    .map(value -> project.getRootProject().file(value).toPath()).getOrNull();
                Path pixelReports = providers.gradleProperty("iconkitPickerPixelReportsDir")
                    .map(value -> project.getRootProject().file(value).toPath()).getOrNull();
                Path privatePixelReports = providers.gradleProperty("iconkitPickerPrivatePixelReportsDir")
                    .map(value -> project.getRootProject().file(value).toPath()).getOrNull();
                boolean open = !providers.gradleProperty("iconkitPickerNoOpen").map(Boolean::parseBoolean).getOrElse(false);
                int port = providers.gradleProperty("iconkitPickerPort").map(Integer::parseInt).getOrElse(0);
                try (var server = new PickerServer(local, packs, port, pixelReports, privatePixelReports)) {
                    URI uri = server.start();
                    task.getLogger().lifecycle("IconKit Picker: {}", uri);
                    if (open && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                        try {
                            Desktop.getDesktop().browse(uri);
                        } catch (IOException error) {
                            task.getLogger().info("Open the printed URL in your browser", error);
                        }
                    }
                    server.awaitShutdown();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (IOException error) {
                    throw new GradleException("Could not start IconKit Picker", error);
                }
            });
        });
    }
}
