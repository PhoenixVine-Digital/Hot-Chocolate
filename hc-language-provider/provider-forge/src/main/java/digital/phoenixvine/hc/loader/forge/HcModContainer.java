package digital.phoenixvine.hc.loader.forge;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.EventBusErrorMessage;
import net.minecraftforge.eventbus.api.BusBuilder;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.IEventListener;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingException;
import net.minecraftforge.fml.ModLoadingStage;
import net.minecraftforge.fml.event.IModBusEvent;
import net.minecraftforge.fml.javafmlmod.AutomaticEventSubscriber;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.MarkerManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Optional;

/**
 * The container of a Hot Chocolate mod on Forge 1.20.1: like FML's own, but instead of constructing a {@code @Mod} class it calls the
 * entry functions of the class the Hot Chocolate compiler wrote ({@code mod_construct}, then {@code client_construct} on a client or
 * {@code server_construct} on a dedicated server). Each may take any of an {@link IEventBus} (the mod bus), the {@link ModContainer}
 * and the {@link Dist}, in any order, or nothing.
 */
public final class HcModContainer extends ModContainer {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final Marker LOADING = MarkerManager.getMarker("LOADING");

    private final ModFileScanData scanResults;
    private final IEventBus eventBus;
    private final Class<?> entryClass;

    public HcModContainer(IModInfo info, String entryClassName, ModFileScanData scanResults, ModuleLayer gameLayer) {
        super(info);
        this.scanResults = scanResults;
        activityMap.put(ModLoadingStage.CONSTRUCT, this::constructMod);
        this.eventBus = BusBuilder.builder().setExceptionHandler(this::onEventFailed).setTrackPhases(false)
                .markerType(IModBusEvent.class).useModLauncher().build();
        this.contextExtension = () -> null; // FML reads this when a mod registers config or extension points
        this.configHandler = Optional.of(ce -> this.eventBus.post(ce.self()));
        try {
            var module = gameLayer.findModule(info.getOwningFile().moduleName()).orElseThrow();
            this.entryClass = Class.forName(module, entryClassName);
            if (this.entryClass == null) throw new ClassNotFoundException(entryClassName);
        } catch (Throwable e) {
            LOGGER.error(LOADING, "Failed to load the Hot Chocolate entry class {} of {}", entryClassName, info.getModId(), e);
            throw new ModLoadingException(info, ModLoadingStage.CONSTRUCT, "fml.modloading.failedtoloadmodclass", e);
        }
    }

    private void onEventFailed(IEventBus bus, Event event, IEventListener[] listeners, int index, Throwable error) {
        LOGGER.error(new EventBusErrorMessage(event, index, listeners, error));
    }

    private void constructMod() {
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
            if (e instanceof InvocationTargetException && e.getCause() != null) e = e.getCause();
            LOGGER.error(LOADING, "Failed to construct Hot Chocolate mod {} ({})", getModId(), entryClass.getName(), e);
            throw new ModLoadingException(modInfo, ModLoadingStage.CONSTRUCT, "fml.modloading.failedtoloadmod", e, entryClass);
        }
        try {
            AutomaticEventSubscriber.inject(this, scanResults, entryClass.getClassLoader());
        } catch (Throwable e) {
            LOGGER.error(LOADING, "Failed to register automatic subscribers. ModID: {}", getModId(), e);
            throw new ModLoadingException(modInfo, ModLoadingStage.CONSTRUCT, "fml.modloading.failedtoloadmod", e, entryClass);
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
            if (types[i] == IEventBus.class) args[i] = eventBus;
            else if (types[i] == ModContainer.class || types[i] == HcModContainer.class) args[i] = this;
            else if (types[i] == Dist.class) args[i] = FMLLoader.getDist();
            else throw new IllegalStateException(name + " takes a " + types[i].getName() + ", which the loader cannot supply (it can give an IEventBus, a ModContainer and a Dist)");
        }
        LOGGER.debug(LOADING, "Calling {}.{} for {}", entryClass.getName(), name, getModId());
        method.invoke(null, args);
        return true;
    }

    @Override
    public boolean matches(Object mod) {
        return mod == entryClass;
    }

    @Override
    public Object getMod() {
        return entryClass;
    }

    public IEventBus getEventBus() {
        return eventBus;
    }

    @Override
    protected <T extends Event & IModBusEvent> void acceptEvent(final T e) {
        try {
            this.eventBus.post(e);
        } catch (Throwable t) {
            LOGGER.error(LOADING, "Caught exception during event {} dispatch for modid {}", e, this.getModId(), t);
            throw new ModLoadingException(modInfo, modLoadingStage, "fml.modloading.errorduringevent", t);
        }
    }
}
