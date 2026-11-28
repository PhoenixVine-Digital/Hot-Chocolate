package digital.phoenixvine.hc.loader;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.EventBusErrorMessage;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModLoadingContext;
import net.neoforged.fml.ModLoadingException;
import net.neoforged.fml.ModLoadingIssue;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.fml.javafmlmod.AutomaticEventSubscriber;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforgespi.language.IModInfo;
import net.neoforged.neoforgespi.language.ModFileScanData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.MarkerManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * The container of a Hot Chocolate mod: like FML's own, but instead of constructing a {@code @Mod} class it calls the entry
 * functions of the class the Hot Chocolate compiler wrote. Each function may take any of an {@link IEventBus} (the mod bus), the
 * {@link ModContainer} and the {@link Dist}, in any order, or nothing:
 *
 * <ul>
 *   <li>{@code mod_construct} always (when present);</li>
 *   <li>{@code client_construct} as well on a client;</li>
 *   <li>{@code server_construct} as well on a dedicated server.</li>
 * </ul>
 *
 * Classes annotated {@code @EventBusSubscriber} are registered automatically, as for every other loader.
 */
public final class HcModContainer extends ModContainer {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final Marker LOADING = MarkerManager.getMarker("LOADING");

    private final ModFileScanData scanResults;
    private final IEventBus eventBus;
    private final Module layer;
    private final Class<?> entryClass;

    public HcModContainer(IModInfo info, String entryClassName, ModFileScanData scanResults, ModuleLayer gameLayer) {
        super(info);
        this.scanResults = scanResults;
        this.eventBus = BusBuilder.builder()
                .setExceptionHandler(this::onEventFailed)
                .markerType(IModBusEvent.class)
                .allowPerPhasePost()
                .build();
        this.layer = gameLayer.findModule(info.getOwningFile().moduleName()).orElseThrow();

        var context = ModLoadingContext.get();
        try {
            context.setActiveContainer(this);
            try {
                this.entryClass = Class.forName(layer, entryClassName);
                if (this.entryClass == null) throw new ClassNotFoundException(entryClassName);
            } catch (Throwable e) {
                LOGGER.error(LOADING, "Failed to load the Hot Chocolate entry class {} of {}", entryClassName, info.getModId(), e);
                throw new ModLoadingException(ModLoadingIssue.error("hotchocolate.loader.noentryclass", info.getModId(), entryClassName)
                        .withCause(e).withAffectedMod(info));
            }
        } finally {
            context.setActiveContainer(null);
        }
    }

    private void onEventFailed(IEventBus bus, Event event, EventListener[] listeners, int index, Throwable error) {
        LOGGER.error(new EventBusErrorMessage(event, index, listeners, error));
    }

    @Override
    protected void constructMod() {
        try {
            boolean found = call("mod_construct");
            if (FMLLoader.getDist() == Dist.CLIENT) {
                found |= call("client_construct");
            } else {
                found |= call("server_construct");
            }
            if (!found) {
                LOGGER.warn(LOADING, "{} has no mod_construct, client_construct or server_construct function: nothing to run", entryClass.getName());
            }
        } catch (Throwable e) {
            if (e instanceof InvocationTargetException) e = e.getCause();
            LOGGER.error(LOADING, "Failed to construct Hot Chocolate mod {} ({})", getModId(), entryClass.getName(), e);
            throw new ModLoadingException(ModLoadingIssue.error("fml.modloadingissue.failedtoloadmod").withCause(e).withAffectedMod(modInfo));
        }
        try {
            AutomaticEventSubscriber.inject(this, scanResults, layer);
        } catch (Throwable e) {
            LOGGER.error(LOADING, "Failed to register automatic subscribers. ModID: {}", getModId(), e);
            throw new ModLoadingException(ModLoadingIssue.error("fml.modloadingissue.failedtoloadmod").withCause(e).withAffectedMod(modInfo));
        }
    }

    /** Calls the public static function {@code name} of the entry class, if there is one; false when there is none. */
    private boolean call(String name) throws Exception {
        Method method = null;
        for (Method m : entryClass.getMethods()) {
            if (m.getName().equals(name) && Modifier.isStatic(m.getModifiers())) {
                if (method != null) throw new IllegalStateException("more than one " + name + " in " + entryClass.getName());
                method = m;
            }
        }
        if (method == null) return false;

        Class<?>[] types = method.getParameterTypes();
        Object[] args = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            if (types[i].isAssignableFrom(IEventBus.class)) args[i] = eventBus;
            else if (types[i].isAssignableFrom(ModContainer.class) && types[i] != Object.class) args[i] = this;
            else if (types[i] == Dist.class) args[i] = FMLLoader.getDist();
            else throw new IllegalStateException(name + " takes a " + types[i].getName() + ", which the loader cannot supply (it can give an IEventBus, a ModContainer and a Dist)");
        }
        LOGGER.debug(LOADING, "Calling {}.{} for {}", entryClass.getName(), name, getModId());
        method.invoke(null, args);
        return true;
    }

    @Override
    public IEventBus getEventBus() {
        return eventBus;
    }
}
