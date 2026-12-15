package dev.oui.paper;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A wall of glowing, invisible item frames holding maps, which exists only for one player: the
 * frames and the map pixels are sent as packets, the world is not touched and nobody else sees
 * them. Paper has no API for client-only entities or for sending a map region, so the vanilla
 * packets are built by reflection (Paper runs with Mojang's names, which are stable).
 *
 * <p>Map ids and entity ids come from the top of the int range, far above anything the server
 * hands out, so they never collide with real maps or entities.
 */
final class MapWall {

    /** One frame: its block position, the map id it shows, and its entity id. */
    record Frame(int x, int y, int z, int mapId, int entityId) {}

    private static boolean ready;
    private static Method getHandle, send, dataValue, asNms;
    private static Field connection;
    private static Constructor<?> addEntity, setData, mapPacket, mapPatch, mapIdCtor, removeEntities;
    private static Object frameType, zero, flagsAccessor, itemAccessor;

    private static int nextId = Integer.MAX_VALUE - 1_000_000;

    private MapWall() {}

    /** Fresh ids for one wall's frames and maps (the same number serves as both). */
    static synchronized int allocate(int count) {
        nextId -= count;
        if (nextId < Integer.MAX_VALUE - 900_000_000) nextId = Integer.MAX_VALUE - 1_000_000 - count;
        return nextId;
    }

    static void init() throws ReflectiveOperationException {
        if (ready) return;
        Class<?> craftPlayer = Class.forName(Bukkit.getServer().getClass().getPackageName() + ".entity.CraftPlayer");
        getHandle = craftPlayer.getMethod("getHandle");
        Class<?> serverPlayer = Class.forName("net.minecraft.server.level.ServerPlayer");
        connection = serverPlayer.getField("connection");
        Class<?> packet = Class.forName("net.minecraft.network.protocol.Packet");
        send = connection.getType().getMethod("send", packet);

        Class<?> entityType = Class.forName("net.minecraft.world.entity.EntityType");
        Class<?> vec3 = Class.forName("net.minecraft.world.phys.Vec3");
        zero = vec3.getField("ZERO").get(null);
        try {
            frameType = Class.forName("net.minecraft.world.entity.EntityTypes").getField("GLOW_ITEM_FRAME").get(null);
        } catch (ClassNotFoundException | NoSuchFieldException e) {
            frameType = entityType.getField("GLOW_ITEM_FRAME").get(null);
        }
        addEntity = Class.forName("net.minecraft.network.protocol.game.ClientboundAddEntityPacket").getConstructor(
            int.class, UUID.class, double.class, double.class, double.class, float.class, float.class, entityType, int.class, vec3, double.class);

        Class<?> accessor = Class.forName("net.minecraft.network.syncher.EntityDataAccessor");
        Class<?> dataValueClass = Class.forName("net.minecraft.network.syncher.SynchedEntityData$DataValue");
        dataValue = dataValueClass.getMethod("create", accessor, Object.class);
        Field flags = Class.forName("net.minecraft.world.entity.Entity").getDeclaredField("DATA_SHARED_FLAGS_ID");
        flags.setAccessible(true);
        flagsAccessor = flags.get(null);
        Field item = Class.forName("net.minecraft.world.entity.decoration.ItemFrame").getDeclaredField("DATA_ITEM");
        item.setAccessible(true);
        itemAccessor = item.get(null);
        setData = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket").getConstructor(int.class, List.class);
        asNms = Class.forName(Bukkit.getServer().getClass().getPackageName() + ".inventory.CraftItemStack").getMethod("asNMSCopy", ItemStack.class);

        Class<?> mapId = Class.forName("net.minecraft.world.level.saveddata.maps.MapId");
        mapIdCtor = mapId.getConstructor(int.class);
        Class<?> patch = Class.forName("net.minecraft.world.level.saveddata.maps.MapItemSavedData$MapPatch");
        mapPatch = patch.getConstructor(int.class, int.class, int.class, int.class, byte[].class);
        mapPacket = Class.forName("net.minecraft.network.protocol.game.ClientboundMapItemDataPacket")
            .getConstructor(mapId, byte.class, boolean.class, Optional.class, Optional.class);
        removeEntities = Class.forName("net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket").getConstructor(int[].class);
        ready = true;
    }

    private static void send(Player p, Object packet) throws ReflectiveOperationException {
        send.invoke(connection.get(getHandle.invoke(p)), packet);
    }

    /**
     * Shows the frames (with maps, or empty as click catchers). facing is the vanilla 3D direction value the frames face
     * (2 north, 3 south, 4 west, 5 east), i.e. toward the player.
     */
    @SuppressWarnings("deprecation")
    static void spawn(Player p, List<Frame> frames, int facing, boolean maps) throws ReflectiveOperationException {
        init();
        for (Frame f : frames) {
            send(p, addEntity.newInstance(f.entityId(), UUID.randomUUID(), f.x() + 0.5, f.y() + 0.5, f.z() + 0.5, 0f, 0f, frameType, facing, zero, 0.0));
            if (!maps) {
                // An empty invisible frame: nothing to see, but it catches right clicks.
                send(p, setData.newInstance(f.entityId(), List.of(dataValue.invoke(null, flagsAccessor, (byte) 0x20))));
                continue;
            }
            ItemStack map = new ItemStack(Material.FILLED_MAP);
            map.editMeta(MapMeta.class, m -> m.setMapId(f.mapId()));
            Object invisible = dataValue.invoke(null, flagsAccessor, (byte) 0x20);
            Object item = dataValue.invoke(null, itemAccessor, asNms.invoke(null, map));
            send(p, setData.newInstance(f.entityId(), List.of(invisible, item)));
        }
    }

    /** Sends a rectangle of map colors (row-major, w*h bytes) to one map. */
    static void patch(Player p, int mapId, int x, int y, int w, int h, byte[] colors) throws ReflectiveOperationException {
        Object patch = mapPatch.newInstance(x, y, w, h, colors);
        send(p, mapPacket.newInstance(mapIdCtor.newInstance(mapId), (byte) 0, true, Optional.empty(), Optional.of(patch)));
    }

    static void remove(Player p, List<Frame> frames) throws ReflectiveOperationException {
        int[] ids = new int[frames.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = frames.get(i).entityId();
        send(p, removeEntities.newInstance((Object) ids));
    }
}
