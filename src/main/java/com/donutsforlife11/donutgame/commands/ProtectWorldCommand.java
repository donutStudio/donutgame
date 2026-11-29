package com.donutsforlife11.donutgame.commands;

import org.bukkit.Bukkit;
import org.bukkit.World;

import com.donutsforlife11.donutgame.internal.command.PluginCommand;
import com.donutsforlife11.donutgame.internal.player.WorldProtectionService;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

public final class ProtectWorldCommand implements PluginCommand {
    public static final String PERMISSION = "donutgame.command.protectworld";
    private final WorldProtectionService protection;

    public ProtectWorldCommand(WorldProtectionService protection) {
        this.protection = protection;
    }

    @Override
    public LiteralCommandNode<CommandSourceStack> node() {
        return Commands.literal("protectworld").requires(source -> source.getSender().hasPermission(PERMISSION)).executes(context -> {
            context.getSource().getSender().sendMessage(Component.text("Usage: /protectworld <world_name> true|false", NamedTextColor.RED));
            return Command.SINGLE_SUCCESS;
        }).then(Commands.argument("world_name", StringArgumentType.word()).suggests((context, builder) -> {
            String prefix = builder.getRemainingLowerCase();
            for (World world : Bukkit.getWorlds()) {
                if (world.getName().toLowerCase(java.util.Locale.ROOT).startsWith(prefix)) {
                    builder.suggest(world.getName());
                }
            }
            return builder.buildFuture();
        }).then(Commands.argument("protected", BoolArgumentType.bool()).executes(context -> {
            World world = Bukkit.getWorld(StringArgumentType.getString(context, "world_name"));
            if (world == null) {
                context.getSource().getSender().sendMessage(Component.text("World not found.", NamedTextColor.RED));
                return 0;
            }
            boolean protect = BoolArgumentType.getBool(context, "protected");
            protection.setProtected(world, protect);
            context.getSource().getSender().sendMessage(Component.text("Protection for " + world.getName() + ": " + protect, NamedTextColor.GREEN));
            return Command.SINGLE_SUCCESS;
        }))).build();
    }

    @Override
    public String description() {
        return "Protects a loaded world from non-creative player changes";
    }
}
