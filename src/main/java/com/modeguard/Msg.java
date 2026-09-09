package com.modeguard;

import org.bukkit.command.CommandSender;

/** 消息发送助手（& -> § 颜色码） */
public final class Msg {

    private final Config config;

    public Msg(Config config) {
        this.config = config;
    }

    public void denyMode(CommandSender sender, String mode) {
        sender.sendMessage(color(config.msgDeniedMode().replace("%mode%", mode)));
    }

    public void denyOthers(CommandSender sender) {
        sender.sendMessage(color(config.msgDeniedOthers()));
    }

    public void commandLayerUnavailable(CommandSender sender) {
        sender.sendMessage(color(config.msgCommandLayerUnavailable()));
    }

    public void sweepReverted(CommandSender sender, String mode, String revert) {
        sender.sendMessage(color(config.msgSweepReverted()
                .replace("%mode%", mode)
                .replace("%revert%", revert)));
    }

    static String color(String s) {
        return s.replace('&', '\u00A7');
    }
}
