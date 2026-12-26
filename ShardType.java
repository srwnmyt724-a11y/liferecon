package me.liferecon;

import net.kyori.adventure.text.format.NamedTextColor;

public enum ShardType {
    STRENGTH("Strength", NamedTextColor.RED),
    SPEED("Speed", NamedTextColor.AQUA),
    FLAME("Flame", NamedTextColor.GOLD),
    SNAKE("Snake", NamedTextColor.GREEN),
    WATER("Water", NamedTextColor.DARK_AQUA),
    WIND("Wind", NamedTextColor.GRAY);

    final String title;
    final NamedTextColor color;

    ShardType(String title, NamedTextColor color) { this.title = title; this.color = color; }
}
