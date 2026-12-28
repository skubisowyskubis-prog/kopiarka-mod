package pl.kopiarka;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.*;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.*;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public class KopiarkaClient implements ClientModInitializer {
    static BlockPos pos;                 // dol maszyny (skrzynia)
    static boolean lever, counterHud = true, notify = true, outline = true, labels = true, reset = true;
    static int seconds = 9, ticks, copies;
    static double money;
    static final List<ItemStack> inside = new ArrayList<>();
    static final Path PRICES = FabricLoader.getInstance().getConfigDir().resolve("kopiarka-ceny.properties");

    private static KeyBinding key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(
                new KeyBinding(name, InputUtil.Type.KEYSYM, code, "Kopiarka"));
    }

    @Override
    public void onInitializeClient() {
        KeyBinding menu = key("Menu kopiarki", GLFW.GLFW_KEY_K);
        KeyBinding insert = key("Wloz item z reki", GLFW.GLFW_KEY_J);
        KeyBinding pull = key("Dzwignia", GLFW.GLFW_KEY_L);

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null) return;
            while (menu.wasPressed()) mc.setScreen(new Menu());
            while (insert.wasPressed()) {
                ItemStack held = mc.player.getMainHandStack();
                if (pos == null || held.isEmpty()) say("Postaw maszyne i wez item do reki");
                else if (inside.size() >= 27) say("Shulker jest pelny");
                else {
                    inside.add(held.copy());
                    say("Wlozono: " + held.getName().getString());
                }
            }
            while (pull.wasPressed()) {
                if (pos == null) continue;
                lever = !lever;
                ticks = 0;
                say(lever ? "Kopiarka wlaczona" : "Kopiarka wylaczona");
            }
            if (pos == null || !lever || inside.isEmpty() || mc.isPaused()) return;
            if (++ticks < seconds * 20) return;
            ticks = 0;
            Properties prices = prices();
            for (ItemStack stack : inside) {
                copies += stack.getCount();
                String id = Registries.ITEM.getId(stack.getItem()).toString();
                try {
                    money += Double.parseDouble(prices.getProperty(id, "0").trim()) * stack.getCount();
                } catch (NumberFormatException ignored) { }
            }
            say("Skopiowano zawartosc shulkera");
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            pos = null;
            lever = false;
            inside.clear();
            if (reset) { money = 0; copies = 0; }
        });

        HudRenderCallback.EVENT.register((ctx, tickCounter) -> {
            if (!counterHud || pos == null) return;
            TextRenderer font = MinecraftClient.getInstance().textRenderer;
            ctx.drawTextWithShadow(font, "Kopie: " + copies, 6, 6, 0xFFFFFF);
            ctx.drawTextWithShadow(font, "Wartosc: " + money() , 6, 18, 0x55FF55);
        });

        WorldRenderEvents.AFTER_ENTITIES.register(KopiarkaClient::render);
    }

    static String money() {
        return String.format("%.0f $", money);
    }

    static void say(String text) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (notify && mc.player != null) mc.player.sendMessage(Text.literal(text), true);
    }

    static Properties prices() {
        Properties p = new Properties();
        try {
            if (!Files.exists(PRICES)) {
                Files.writeString(PRICES, "# cena za 1 sztuke\nminecraft\\:diamond=100\nminecraft\\:netherite_ingot=1000\n");
            }
            try (Reader r = Files.newBufferedReader(PRICES)) { p.load(r); }
        } catch (IOException e) {
            say("Nie mozna odczytac pliku cen");
        }
        return p;
    }

    static void render(WorldRenderContext context) {
        if (pos == null || context.consumers() == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        MatrixStack m = context.matrixStack();
        VertexConsumerProvider consumers = context.consumers();
        Vec3d cam = context.camera().getPos();

        m.push();
        m.translate(pos.getX() - cam.x, pos.getY() - cam.y, pos.getZ() - cam.z);

        BlockState[] stack = {
                Blocks.CHEST.getDefaultState(),
                Blocks.HOPPER.getDefaultState(),
                Blocks.SHULKER_BOX.getDefaultState()
        };
        for (int y = 0; y < stack.length; y++) {
            block(mc, m, consumers, stack[y], 0, y, 0);
        }
        BlockState leverState = Blocks.LEVER.getDefaultState()
                .with(LeverBlock.FACE, BlockFace.WALL)
                .with(LeverBlock.FACING, Direction.EAST)
                .with(LeverBlock.POWERED, lever);
        block(mc, m, consumers, leverState, 1, 1, 0);

        if (outline) {
            VertexRendering.drawBox(m, consumers.getBuffer(RenderLayer.getLines()),
                    0, 0, 0, 1, 3, 1, 0f, 1f, 0f, 1f);
        }

        if (labels) {
            m.translate(0.5, 3.6, 0.5);
            m.multiply(context.camera().getRotation());
            m.scale(0.025f, -0.025f, 0.025f);
            int filled = lever ? ticks * 10 / (seconds * 20) : 0;
            label(mc, m, consumers, "KOPIARKA", 0, 0x55FF55);
            label(mc, m, consumers, "|".repeat(filled) + ".".repeat(10 - filled), 10, 0xFFFFFF);
        }
        m.pop();
    }

    static void block(MinecraftClient mc, MatrixStack m, VertexConsumerProvider consumers,
                      BlockState state, int x, int y, int z) {
        m.push();
        m.translate(x, y, z);
        mc.getBlockRenderManager().renderBlockAsEntity(state, m, consumers,
                LightmapTextureManager.MAX_LIGHT_COORDINATE, OverlayTexture.DEFAULT_UV);
        m.pop();
    }

    static void label(MinecraftClient mc, MatrixStack m, VertexConsumerProvider consumers,
                      String text, int y, int color) {
        TextRenderer font = mc.textRenderer;
        font.draw(text, -font.getWidth(text) / 2f, y, color, true, m.peek().getPositionMatrix(),
                consumers, TextRenderer.TextLayerType.NORMAL, 0, LightmapTextureManager.MAX_LIGHT_COORDINATE);
    }

    static class Menu extends Screen {
        private int row;

        Menu() { super(Text.literal("Kopiarka")); }

        private void add(String name, String value, Runnable action) {
            addDrawableChild(ButtonWidget.builder(Text.literal(name + ":  " + value), b -> {
                action.run();
                clearAndInit();
            }).dimensions(width / 2 - 120, 30 + row++ * 21, 240, 20).build());
        }

        private static String onOff(boolean b) { return b ? "§aWŁ" : "§cWYŁ"; }

        @Override
        protected void init() {
            row = 0;
            add("Postaw / przenieś maszynę", "postaw", () -> {
                if (client.crosshairTarget instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                    pos = hit.getBlockPos().offset(hit.getSide());
                } else say("Spójrz na blok");
            });
            add("Usuń maszynę", "usuń", () -> { pos = null; lever = false; });
            add("Czas kopiowania (klik zmienia)", seconds + " s", () -> { seconds = seconds % 30 + 1; ticks = 0; });
            add("Licznik na ekranie", onOff(counterHud), () -> counterHud = !counterHud);
            add("Powiadomienia", onOff(notify), () -> notify = !notify);
            add("Zielony obrys", onOff(outline), () -> outline = !outline);
            add("Pasek i napisy", onOff(labels), () -> labels = !labels);
            add("Zeruj licznik po wyjściu", onOff(reset), () -> reset = !reset);
            add("Ceny itemów", "otwórz", () -> { prices(); Util.getOperatingSystem().open(PRICES.toFile()); });
            add("Wyzeruj licznik", money(), () -> money = 0);
            add("Wyczyść kopie", String.valueOf(copies), () -> { copies = 0; inside.clear(); });
        }

        @Override
        public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
            super.render(ctx, mouseX, mouseY, delta);
            ctx.drawCenteredTextWithShadow(textRenderer, title, width / 2, 14, 0xFFFFFF);
        }

        @Override
        public boolean shouldPause() { return false; }
    }
}
