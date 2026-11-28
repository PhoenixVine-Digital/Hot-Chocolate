package digital.phoenixvine.hc.loader;

import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModLoadingException;
import net.neoforged.fml.ModLoadingIssue;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.language.IModLanguageLoader;
import net.neoforged.neoforgespi.language.ModFileScanData;

/**
 * The Hot Chocolate language provider. A mod declares {@code modLoader = "hotchocolate"} in its neoforge.mods.toml and names the class that
 * holds its entry functions in a mod property:
 *
 * <pre>
 * [modproperties.mymod]
 * entry = "com.example.mymod.hc.hcCompileMerged1"
 * </pre>
 *
 * That class is the one the Hot Chocolate compiler writes (the driver class holding the top-level functions). The loader calls its
 * {@code mod_construct} function when the mod is constructed (plus {@code client_construct} on the client and {@code server_construct}
 * on a dedicated server, when they exist), so a Hot Chocolate mod needs no Java entry class.
 */
public final class HotChocolateLoader implements IModLanguageLoader {
    public static final String NAME = "hotchocolate";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String version() {
        String v = HotChocolateLoader.class.getPackage().getImplementationVersion();
        return v == null ? "0.0.0" : v;
    }

    @Override
    public ModContainer loadMod(IModInfo info, ModFileScanData scanData, ModuleLayer layer) throws ModLoadingException {
        Object entry = info.getModProperties().get("entry");
        if (!(entry instanceof String entryClass) || entryClass.isBlank()) {
            throw new ModLoadingException(ModLoadingIssue.error("hotchocolate.loader.noentry", info.getModId()).withAffectedMod(info));
        }
        return new HcModContainer(info, entryClass, scanData, layer);
    }
}
