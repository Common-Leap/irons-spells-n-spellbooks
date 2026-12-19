package io.redspace.ironsspellbooks.config;

import io.redspace.ironsspellbooks.IronsSpellbooks;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.loader.api.FabricLoader;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

public final class ConfigBootstrap {
    private static final String[] PREFIXES = new String[] {
            "net.neoforged",
            "net.minecraftforge"
    };

    private ConfigBootstrap() {
    }

    public static void registerConfigs() {
        if (registerWithConfigApiPort()) {
            return;
        }
        boolean registered = false;
        for (String prefix : PREFIXES) {
            if (tryRegister(prefix)) {
                registered = true;
                break;
            }
        }
        if (!registered) {
            IronsSpellbooks.LOGGER.warn("Failed to register configs via config API port; defaults will be used.");
        }
    }

    /**
     * Forge Config API Port ships the real ModConfigSpec, whose values throw until they are registered and loaded.
     * It is an optional dependency, hence the reflection.
     */
    private static boolean registerWithConfigApiPort() {
        String api = "fuzs.forgeconfigapiport.fabric.api.v5.";
        if (!FabricLoader.getInstance().isModLoaded("forgeconfigapiport")) {
            return false;
        }
        try {
            Class<?> registryClass = Class.forName(api + "ConfigRegistry");
            Object registry = registryClass.getField("INSTANCE").get(null);
            Class<?> typeClass = Class.forName("net.neoforged.fml.config.ModConfig$Type");
            Method register = registryClass.getMethod("register", String.class, typeClass,
                    Class.forName("net.neoforged.fml.config.IConfigSpec"), String.class);
            // Listen first: client configs load as soon as they are registered.
            listen(api, "Loading", "loading");
            listen(api, "Reloading", "reloading");
            for (Object type : typeClass.getEnumConstants()) {
                switch (type.toString().toUpperCase(Locale.ROOT)) {
                    case "SERVER" -> register.invoke(registry, IronsSpellbooks.MODID, type, ServerConfigs.SPEC, "irons_spellbooks-server.toml");
                    case "CLIENT" -> {
                        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT) {
                            register.invoke(registry, IronsSpellbooks.MODID, type, ClientConfigs.SPEC, "irons_spellbooks-client.toml");
                        }
                    }
                    default -> { }
                }
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            IronsSpellbooks.LOGGER.error("Could not register configs with Forge Config API Port", e);
            return false;
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void listen(String api, String listener, String event) throws ReflectiveOperationException {
        Class<?> listenerClass = Class.forName(api + "ModConfigEvents$" + listener);
        Event<Object> events = (Event) Class.forName(api + "ModConfigEvents").getMethod(event, String.class).invoke(null, IronsSpellbooks.MODID);
        events.register(Proxy.newProxyInstance(listenerClass.getClassLoader(), new Class<?>[]{listenerClass}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> "Iron's Spells config listener";
                };
            }
            Object type = args[0].getClass().getMethod("getType").invoke(args[0]);
            if (type.toString().equalsIgnoreCase("SERVER")) {
                SpellRegistry.onConfigReload();
                ServerConfigs.onConfigReload();
            } else {
                ClientConfigs.onConfigReload();
            }
            return null;
        }));
    }

    private static boolean tryRegister(String prefix) {
        try {
            Class<?> contextClass = Class.forName(prefix + ".fml.ModLoadingContext");
            Method getMethod = contextClass.getMethod("get");
            Object context = getMethod.invoke(null);

            Class<?> typeClass = Class.forName(prefix + ".fml.config.ModConfig$Type");
            Object serverType = Enum.valueOf(typeClass.asSubclass(Enum.class), "SERVER");
            Object clientType = Enum.valueOf(typeClass.asSubclass(Enum.class), "CLIENT");

            Method registerMethod = findRegisterMethod(contextClass, typeClass);
            if (registerMethod == null) {
                return false;
            }

            if (registerMethod.getParameterCount() == 2) {
                registerMethod.invoke(context, serverType, ServerConfigs.SPEC);
                registerMethod.invoke(context, clientType, ClientConfigs.SPEC);
            } else {
                registerMethod.invoke(context, serverType, ServerConfigs.SPEC, "irons_spellbooks-server.toml");
                registerMethod.invoke(context, clientType, ClientConfigs.SPEC, "irons_spellbooks-client.toml");
            }
            IronsSpellbooks.LOGGER.info("Registered configs via {}.fml.ModLoadingContext", prefix);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Method findRegisterMethod(Class<?> contextClass, Class<?> typeClass) {
        for (Method method : contextClass.getMethods()) {
            if (!method.getName().equals("registerConfig")) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length < 2 || params.length > 3) {
                continue;
            }
            if (!params[0].equals(typeClass)) {
                continue;
            }
            if (!params[1].isAssignableFrom(ModConfigSpec.class)) {
                continue;
            }
            if (params.length == 3 && !params[2].equals(String.class)) {
                continue;
            }
            return method;
        }
        return null;
    }
}
