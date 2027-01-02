package cs2_config_package;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class Cs2ConfigLayout {
    private static final Logger LOGGER = LogUtils.getLogger();

    private Cs2ConfigLayout() {}

    public static String relativePath(String fileName) {
        Path root = FMLPaths.CONFIGDIR.get();
        return root.relativize(prepare(fileName)).toString().replace('\\', '/');
    }

    public static Path prepare(String fileName) {
        return prepare(FMLPaths.CONFIGDIR.get(), fileName);
    }

    static Path prepare(Path root, String fileName) {
        Path legacy = root.resolve(fileName);
        Path destination = root.resolve("cs2").resolve(fileName);
        try {
            Files.createDirectories(destination.getParent());
            if (Files.notExists(legacy, NOFOLLOW_LINKS)) return destination;
            if (!Files.isRegularFile(legacy, NOFOLLOW_LINKS)) {
                LOGGER.warn("CS2 config: skipping legacy path {} because it is not a regular file", legacy);
                return destination;
            }
            try {
                Files.move(legacy, destination);
                LOGGER.info("CS2 config: migrated {} to {}", legacy, destination);
            } catch (FileAlreadyExistsException conflict) {
                if (!Files.isRegularFile(destination, NOFOLLOW_LINKS)) throw conflict;
                Path backup = backUp(legacy);
                LOGGER.info("CS2 config: kept {}; backed up {} to {}", destination, legacy, backup);
            }
        } catch (IOException exception) {
            Path active = Files.isRegularFile(destination, NOFOLLOW_LINKS)
                    || !Files.isRegularFile(legacy, NOFOLLOW_LINKS) ? destination : legacy;
            LOGGER.error("CS2 config: could not migrate {} to {}. Using {} for this load, retrying on next load.",
                    legacy, destination, active, exception);
            return active;
        }
        return destination;
    }

    private static Path backUp(Path legacy) throws IOException {
        for (int index = 0; ; index++) {
            String suffix = index == 0 ? ".legacy.bak" : ".legacy." + index + ".bak";
            Path backup = legacy.resolveSibling(legacy.getFileName() + suffix);
            try {
                return Files.move(legacy, backup);
            } catch (FileAlreadyExistsException conflict) {
                // Keep any previous backup and try the next name.
            }
        }
    }
}
