import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.game.GameProviderHelper;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.MappingConfiguration;

class RemapOrnithe {
    public static void main(String[] args) throws Exception {
        var mapping = new MappingConfiguration();
        var launcher = (FabricLauncher) Proxy.newProxyInstance(
                FabricLauncher.class.getClassLoader(), new Class<?>[] {FabricLauncher.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getMappingConfiguration" -> mapping;
                    case "getEnvironmentType" -> EnvType.CLIENT;
                    case "isDevelopment" -> false;
                    case "getClassPath" -> List.of();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var folder = Path.of(args[0]).toAbsolutePath();
        var jars = new LinkedHashMap<String, Path>();
        jars.put("client", folder.resolve("client.jar"));
        jars.put("realms", folder.resolve("realms.jar"));
        var remapped = GameProviderHelper.deobfuscate(
                jars, "official", "minecraft", "1.8.9", folder, launcher);
        Files.copy(remapped.get("client"), folder.resolve("ornithe-client.jar"),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.move(remapped.get("realms"), folder.resolve("runtime.jar"),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
