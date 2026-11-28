package digital.phoenixvine.hc.loader.forge;

import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ILifecycleEvent;
import net.minecraftforge.forgespi.language.IModLanguageProvider;
import net.minecraftforge.forgespi.language.ModFileScanData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The Hot Chocolate language provider for Forge 1.20.1 (FML 47). A mod declares {@code modLoader = "hotchocolate"} in its mods.toml and
 * names the class that holds its entry functions in a mod property:
 *
 * <pre>
 * [modproperties.mymod]
 * entry = "com.example.mymod.hc.hcCompileMerged1"
 * </pre>
 *
 * This is the same contract as the NeoForge 21.1 provider; only the loader API differs (here {@code IModLanguageProvider}, which scans
 * the mod file and hands back one loader per mod id).
 */
public final class HotChocolateForgeProvider implements IModLanguageProvider {
    private static final Logger LOGGER = LogManager.getLogger();
    public static final String NAME = "hotchocolate";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Consumer<ModFileScanData> getFileVisitor() {
        return scan -> {
            Map<String, Target> targets = new HashMap<>();
            for (IModFileInfo file : scan.getIModInfoData()) {
                for (IModInfo mod : file.getMods()) {
                    Object entry = mod.getModProperties().get("entry");
                    if (entry instanceof String name && !name.isBlank()) {
                        LOGGER.debug("Found Hot Chocolate mod {} with entry {}", mod.getModId(), name);
                        targets.put(mod.getModId(), new Target(name, mod.getModId()));
                    }
                }
            }
            scan.addLanguageLoader(targets);
        };
    }

    @Override
    public <R extends ILifecycleEvent<R>> void consumeLifecycleEvent(Supplier<R> consumeEvent) {
    }

    private record Target(String entryClass, String modId) implements IModLanguageLoader {
        @SuppressWarnings("unchecked")
        @Override
        public <T> T loadMod(IModInfo info, ModFileScanData scanResults, ModuleLayer gameLayer) {
            // this provider class sits in a parent class loader; the container extends ModContainer, so it must be loaded by the game's
            // loader (the context class loader), exactly as FML's own java provider does
            try {
                Class<?> container = Class.forName("digital.phoenixvine.hc.loader.forge.HcModContainer", true, Thread.currentThread().getContextClassLoader());
                Constructor<?> ctor = container.getConstructor(IModInfo.class, String.class, ModFileScanData.class, ModuleLayer.class);
                return (T) ctor.newInstance(info, entryClass, scanResults, gameLayer);
            } catch (InvocationTargetException e) {
                if (e.getTargetException() instanceof RuntimeException re) throw re;
                throw new IllegalStateException("Failed to build Hot Chocolate mod " + modId, e.getTargetException());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Unable to load the Hot Chocolate mod container for " + modId, e);
            }
        }
    }
}
