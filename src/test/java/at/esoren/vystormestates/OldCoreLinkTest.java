package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Regression for 1.24.0: the plugin did not enable on Core 0.65.0 ({@code NoClassDefFoundError Ui$MapElement}) because the hub
 * panel named Core 0.76.0 map classes in a method body of {@code SetupMenus}, and class verification loads them. Core types
 * newer than the minimum Core ({@link EstatesPlugin#MIN_CORE}) may only appear in classes that are reached after a capability
 * check. This test hides those Core classes from a class loader and links every class on the enable path.
 */
class OldCoreLinkTest {
    /** Core classes that do not exist on Core 0.65.0, with the only plugin classes allowed to name them. */
    private static final String[] NEWER_CORE = {
            "Vystorm.vystorm_core.panel.MapView", "Vystorm.vystorm_core.panel.MapMarker", "Vystorm.vystorm_core.panel.Ui$MapElement",
            "Vystorm.vystorm_core.hub.HubInterface", "Vystorm.vystorm_core.hub.HubItemInterface",
            "Vystorm.vystorm_core.picker.PlayerPick", "Vystorm.vystorm_core.picker.PickersInterface",
            "Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingInfo", "Vystorm.vystorm_core.region.AreaFlags"};
    private static final Set<String> ISOLATED = Set.of("HubMap", "SetupBar$CoreHubItem", "EstatesPicks", "EstatesRankings", "EstateFlags$Registration");

    /** Loads the plugin's own classes from the test class path, hides the newer Core classes and nothing else. */
    private static final class OldCoreLoader extends ClassLoader {
        OldCoreLoader() { super(OldCoreLinkTest.class.getClassLoader()); }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            for (String hidden : NEWER_CORE) if (name.equals(hidden) || name.startsWith(hidden + "$")) throw new ClassNotFoundException(name);
            if (!name.startsWith("at.esoren.vystormestates.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> own = findLoadedClass(name);
                if (own == null) {
                    try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                        if (in == null) throw new ClassNotFoundException(name);
                        byte[] bytes = in.readAllBytes();
                        own = defineClass(name, bytes, 0, bytes.length);
                    } catch (IOException e) { throw new ClassNotFoundException(name, e); }
                }
                if (resolve) resolveClass(own);
                return own;
            }
        }
    }

    private static List<String> mainClasses() throws Exception {
        var dir = java.nio.file.Path.of(EstatesPlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (var files = java.nio.file.Files.walk(dir)) {
            List<String> out = new ArrayList<>();
            files.filter(f -> f.toString().endsWith(".class")).forEach(f -> { String rel = dir.relativize(f).toString().replace(java.io.File.separatorChar, '.'); out.add(rel.substring(0, rel.length() - 6)); });
            return out;
        }
    }

    @Test
    void everyClassLinksWhenTheNewerCoreClassesAreMissing() throws Exception {
        OldCoreLoader loader = new OldCoreLoader();
        List<String> failures = new ArrayList<>();
        List<String> classes = mainClasses();
        assertTrue(classes.size() > 20, "main classes found: " + classes.size());
        for (String name : classes) {
            String simple = name.substring("at.esoren.vystormestates.".length());
            if (ISOLATED.contains(simple)) continue; // reached only behind a capability check or a LinkageError catch
            try { linkOnly(Class.forName(name, false, loader)); }
            catch (LinkageError | ReflectiveOperationException e) { failures.add(simple + ": " + e); }
        }
        assertEquals(List.of(), failures, "classes that do not link on Core 0.65.0");
    }

    /** Verification happens when the class is linked; a no-op reflective call on its constructors forces it without running code. */
    private static void linkOnly(Class<?> type) {
        try { java.lang.invoke.MethodHandles.privateLookupIn(type, java.lang.invoke.MethodHandles.lookup()).ensureInitialized(type); }
        catch (IllegalAccessException | ExceptionInInitializerError ignored) { /* initialisation itself is not the question; verification came first */ }
    }

    @Test
    void newerCoreClassesAreNamedOnlyByTheIsolatedHelpers() throws Exception {
        List<String> offenders = new ArrayList<>();
        for (String name : mainClasses()) {
            String simple = name.substring("at.esoren.vystormestates.".length());
            if (ISOLATED.contains(simple)) continue;
            byte[] bytes;
            try (InputStream in = EstatesPlugin.class.getClassLoader().getResourceAsStream(name.replace('.', '/') + ".class")) { bytes = in.readAllBytes(); }
            String text = new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1);
            for (String core : NEWER_CORE) if (text.contains(core.replace('.', '/'))) offenders.add(simple + " names " + core);
        }
        assertEquals(List.of(), offenders, "Core 0.76+ classes outside HubMap / CoreHubItem / the capability-guarded helpers");
        assertFalse(ISOLATED.isEmpty());
    }
}
