package me.psikuvit.cashClash.util;

import org.bukkit.Bukkit;
import org.bukkit.WorldCreator;

import java.io.File;

/**
 * Where the server keeps its worlds' folders: next to each other in the server's root up to
 * Minecraft 1.21, and from 26.1 in the main world's {@code dimensions/minecraft}, named after the
 * world's (lowercase) key.
 */
public final class WorldFolders {

    private WorldFolders() {
        throw new AssertionError("Nope.");
    }

    /**
     * @return the folder every world's own folder is in
     */
    public static File parent() {
        return Bukkit.getWorlds().getFirst().getWorldFolder().getAbsoluteFile().toPath().normalize().getParent().toFile();
    }

    /**
     * @return what a world's folder is called
     */
    public static String folderName(String worldName) {
        File root = Bukkit.getWorldContainer().getAbsoluteFile().toPath().normalize().toFile();
        return parent().equals(root) ? worldName : new WorldCreator(worldName).key().getKey();
    }

    /**
     * Whether there's a world to load by this name. One still in the server's root counts on 26.1
     * and up: Paper moves it over the first time it's loaded.
     */
    public static boolean exists(String worldName) {
        return new File(parent(), folderName(worldName)).isDirectory()
                || new File(Bukkit.getWorldContainer(), worldName).isDirectory();
    }
}
