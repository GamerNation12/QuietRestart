package com.quietrestart;

import com.mojang.logging.LogUtils;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.UUID;

/** Commands typed on the web page. They run as that player, with exactly the permissions they have in the game. */
final class WebCommands {
    private static final Logger LOGGER = LogUtils.getLogger();

    private WebCommands() {}

    static boolean isOn() {
        return ConfigEdits.get(QuietRestartConfig.WEB_COMMANDS);
    }

    /** Returns why it didn't run, or null. What the command answers shows up on the page. Server thread only. */
    static String run(MinecraftServer server, WebLogins.User user, String typed) {
        String command = SharedConstants.filterText(typed).strip(), whispered = Whispers.fromWeb(server, user, command);
        if (whispered != null) return whispered.isEmpty() ? null : whispered;
        if (!isOn()) return "Commands are turned off on this page.";
        if (command.length() > WebChat.MAX_LENGTH) return "That command is too long.";
        if (user.inGame() == null && !user.operator()) return "Join the game to use commands.";
        if (WebChat.isTooFast(user.id())) return "Slow down a little.";
        LOGGER.info("[QuietRestart] {} ran a command on the web page: {}", user.name(), command);
        WebChat.tell(user.id(), "> " + command);
        server.getCommands().performPrefixedCommand(source(server, user), command);
        return null;
    }

    /** For changes the page shows by itself: other operators and the log hear about them, the page doesn't. */
    static CommandSourceStack quietSource(MinecraftServer server, WebLogins.User user) {
        return source(server, user).withSource(new CommandSource() {
            @Override
            public void sendSystemMessage(Component message) {}

            @Override
            public boolean acceptsSuccess() {
                return false;
            }

            @Override
            public boolean acceptsFailure() {
                return false;
            }

            @Override
            public boolean shouldInformAdmins() {
                return true;
            }
        });
    }

    private static CommandSourceStack source(MinecraftServer server, WebLogins.User user) {
        CommandSource page = new Page(user.id());
        if (user.inGame() != null) return user.inGame().createCommandSourceStack().withSource(page);
        ServerLevel world = server.overworld();
        return new CommandSourceStack(page, Vec3.atLowerCornerOf(world.getSharedSpawnPos()), Vec2.ZERO, world,
                user.level(), user.name(), Component.literal(user.name()), server, null);
    }

    private record Page(UUID player) implements CommandSource {
        @Override
        public void sendSystemMessage(Component message) {
            WebChat.tell(player, message.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return true;
        }
    }
}
