package com.bountyhype;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * BountyHype - client-side only (Fabric, unobfuscated Minecraft 26.3, Java 25).
 * Watches chat for "X added $N to your bounty" style messages and plays tiered hype alerts.
 */
public class BountyHypeClient implements ClientModInitializer {

    // ====== TWEAK THESE ======
    static final double TIER1 = 1_000_000d;      // quiet chime + small banner
    static final double TIER2 = 10_000_000d;     // louder sound + big gold banner
    static final double TIER3 = 100_000_000d;    // galaxy
    static final double TIER_UFO = 500_000_000d; // ufo flies in, shakes, explodes
    static final double TIER4 = 1_000_000_000d;  // nuke
    static final double TIER_2B = 2_000_000_000d;  // city destruction
    static final double TIER_3B = 3_000_000_000d;  // blue screen -> galaxy
    static final double TIER_4B = 4_000_000_000d;  // supernova
    static final double TIER_5B = 5_000_000_000d;  // countdown from 5

    // Matches e.g. "Steve add $ 1M to your bounty." (also "added", no $, etc.)
    // Also: "Steve added 1m to your bounty", "Steve added 2.5b to your bounty", "Steve added $1,000,000 to your bounty"
    // Group 1 = name, 2 = number, 3 = optional k/m/b/t suffix.
    static final Pattern BOUNTY_PATTERN = Pattern.compile(
        "(\\w{3,16})\\s+add(?:s|ed)?\\s+\\$?\\s*([\\d,]+(?:\\.\\d+)?)\\s*([kmbt]?)\\s+to\\s+your\\s+bounty",
        Pattern.CASE_INSENSITIVE);
    // ==========================

    static boolean debug = false;
    static final ArrayDeque<Alert> queue = new ArrayDeque<>();
    static Alert current = null;

    record Cue(long ms, SoundEvent sound, float pitch, float vol) {}

    static class Alert {
        final String name; final double amount; final int tier;
        long start = -1; int nextCue = 0; Cue[] cues; long duration; int variant = 0;
        /** Builds an alert; variant 0 = original animation, 1/2 = rare extra animations. */
        static Alert make(String name, double amount, int variant) {
            Alert a = new Alert(name, amount);
            if (variant <= 0 && a.tier < 6) return a;
            List<Cue> c = new ArrayList<>();
            switch (a.tier * 10 + variant) {
                case 11 -> { // coin shower
                    a.duration = 4500;
                    for (int i = 0; i < 16; i++) c.add(q(i * 160L, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f + i * 0.06f, 0.5f));
                    c.add(q(2600, SoundEvents.PLAYER_LEVELUP, 1.0f, 0.6f));
                }
                case 12 -> { // confetti cannons
                    a.duration = 5000;
                    c.add(q(0, SoundEvents.FIREWORK_ROCKET_BLAST, 1.2f, 0.9f));
                    c.add(q(250, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.5f, 0.5f));
                    c.add(q(900, SoundEvents.FIREWORK_ROCKET_BLAST, 1.4f, 0.9f));
                    c.add(q(1150, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.8f, 0.5f));
                    c.add(q(1500, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 0.7f));
                }
                case 21 -> { // firework show
                    a.duration = 6500;
                    c.add(q(0, SoundEvents.PLAYER_LEVELUP, 1.0f, 0.8f));
                    for (int i = 0; i < 6; i++) {
                        long s0 = 300 + i * 750L;
                        c.add(q(s0, SoundEvents.FIREWORK_ROCKET_LAUNCH, 1.0f, 0.8f));
                        c.add(q(s0 + 600, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.9f + i * 0.05f, 1.0f));
                        c.add(q(s0 + 650, SoundEvents.FIREWORK_ROCKET_TWINKLE, 1.0f, 1.0f));
                    }
                }
                case 22 -> { // lightning strike
                    a.duration = 5500;
                    c.add(q(300, SoundEvents.LIGHTNING_BOLT_THUNDER, 1.0f, 1.5f));
                    c.add(q(1100, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.9f, 1.5f));
                    c.add(q(1900, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.8f, 2.0f));
                    c.add(q(2600, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.7f, 2.0f));
                    c.add(q(3200, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.5f, 3.0f));
                    c.add(q(3200, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.8f, 1.0f));
                    c.add(q(3700, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f));
                }
                case 31 -> { // supernova
                    a.duration = 9500;
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 0.7f, 1.0f));
                    c.add(q(1500, SoundEvents.CONDUIT_ACTIVATE, 1.0f, 1.0f));
                    c.add(q(2400, SoundEvents.TNT_PRIMED, 1.5f, 1.0f));
                    c.add(q(2700, SoundEvents.TNT_PRIMED, 1.8f, 1.0f));
                    c.add(q(3000, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.6f, 3.0f));
                    c.add(q(3000, SoundEvents.WITHER_SPAWN, 0.7f, 1.0f));
                    c.add(q(3000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.6f, 1.0f));
                    c.add(q(3400, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.8f, 1.0f));
                    c.add(q(3600, SoundEvents.ENDER_DRAGON_GROWL, 1.0f, 0.8f));
                    c.add(q(5000, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f));
                }
                case 32 -> { // black hole
                    a.duration = 9500;
                    c.add(q(0, SoundEvents.END_PORTAL_SPAWN, 0.6f, 1.0f));
                    c.add(q(1500, SoundEvents.ENDER_DRAGON_GROWL, 0.5f, 0.8f));
                    c.add(q(2500, SoundEvents.BEACON_AMBIENT, 0.5f, 1.0f));
                    c.add(q(4200, SoundEvents.TNT_PRIMED, 0.6f, 1.0f));
                    c.add(q(5000, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.5f, 3.0f));
                    c.add(q(5000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.7f, 1.0f));
                    c.add(q(5050, SoundEvents.WITHER_SPAWN, 0.8f, 1.0f));
                    c.add(q(6500, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.0f));
                }
                case 41 -> { // mothership laser barrage
                    a.duration = 10500;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 1.4f, 0.8f));
                    c.add(q(0, SoundEvents.FIREWORK_ROCKET_LAUNCH, 0.6f, 1.0f));
                    c.add(q(800, SoundEvents.BEACON_AMBIENT, 1.2f, 1.0f));
                    for (int k = 0; k < 12; k++) c.add(q(1500 + k * 260L, SoundEvents.BLAZE_SHOOT, 1.4f + (k % 3) * 0.1f, 0.8f));
                    c.add(q(5200, SoundEvents.TNT_PRIMED, 1.0f, 1.0f));
                    c.add(q(5500, SoundEvents.TNT_PRIMED, 1.4f, 1.0f));
                    c.add(q(5800, SoundEvents.TNT_PRIMED, 1.8f, 1.0f));
                    c.add(q(6000, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.7f, 3.0f));
                    c.add(q(6000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.7f, 1.0f));
                    c.add(q(6050, SoundEvents.WITHER_SPAWN, 1.0f, 0.8f));
                    c.add(q(6300, SoundEvents.FIREWORK_ROCKET_TWINKLE, 1.0f, 1.0f));
                    c.add(q(7000, SoundEvents.ENDER_DRAGON_GROWL, 1.2f, 0.8f));
                    c.add(q(7800, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f));
                }
                case 42 -> { // ufo crash landing
                    a.duration = 10500;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 1.0f, 0.8f));
                    c.add(q(0, SoundEvents.FIREWORK_ROCKET_LAUNCH, 0.5f, 1.0f));
                    c.add(q(1500, SoundEvents.TNT_PRIMED, 1.0f, 1.0f));
                    c.add(q(2200, SoundEvents.TNT_PRIMED, 1.2f, 1.0f));
                    c.add(q(2800, SoundEvents.TNT_PRIMED, 1.4f, 1.0f));
                    c.add(q(3300, SoundEvents.TNT_PRIMED, 1.6f, 1.0f));
                    c.add(q(3700, SoundEvents.TNT_PRIMED, 1.8f, 1.0f));
                    c.add(q(4000, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.5f, 3.0f));
                    c.add(q(4000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.6f, 1.0f));
                    c.add(q(4050, SoundEvents.WITHER_SPAWN, 0.7f, 1.0f));
                    c.add(q(4300, SoundEvents.FIREWORK_ROCKET_TWINKLE, 0.9f, 1.0f));
                    c.add(q(5000, SoundEvents.ENDER_DRAGON_GROWL, 0.7f, 0.8f));
                    c.add(q(6000, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f));
                }
                case 51 -> { // meteor strike
                    a.duration = 11500;
                    c.add(q(0, SoundEvents.FIREWORK_ROCKET_LAUNCH, 0.4f, 1.0f));
                    c.add(q(0, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.5f, 0.6f));
                    c.add(q(600, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.5f, 0.8f));
                    c.add(q(1200, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.6f, 1.0f));
                    c.add(q(1800, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.6f, 1.5f));
                    c.add(q(2600, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.4f, 3.0f));
                    c.add(q(2600, SoundEvents.WITHER_SPAWN, 0.5f, 1.0f));
                    c.add(q(2600, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.5f, 1.0f));
                    c.add(q(2800, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.6f, 1.0f));
                    c.add(q(3000, SoundEvents.ENDER_DRAGON_GROWL, 0.5f, 1.0f));
                    c.add(q(4500, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.0f));
                }
                case 52 -> { // orbital strike
                    a.duration = 11500;
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 0.6f, 1.0f));
                    c.add(q(0, SoundEvents.TNT_PRIMED, 1.0f, 1.0f));
                    c.add(q(900, SoundEvents.TNT_PRIMED, 1.3f, 1.0f));
                    c.add(q(1800, SoundEvents.TNT_PRIMED, 1.7f, 1.0f));
                    c.add(q(2700, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.4f, 3.0f));
                    c.add(q(2700, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.5f, 1.0f));
                    c.add(q(2700, SoundEvents.WITHER_SPAWN, 0.6f, 1.0f));
                    c.add(q(2950, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.7f, 1.0f));
                    c.add(q(3400, SoundEvents.ENDER_DRAGON_GROWL, 0.5f, 1.0f));
                    c.add(q(4500, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.0f));
                }
                case 13 -> { // piggy bank
                    a.duration = 4500;
                    pings(c, 0, 200, 10, 0.8f, 0.05f, 0.4f);
                    c.add(q(2200, SoundEvents.FIREWORK_ROCKET_BLAST, 1.0f, 1.0f));
                    pings(c, 2200, 60, 14, 1.0f, 0.04f, 0.5f);
                    c.add(q(2400, SoundEvents.PLAYER_LEVELUP, 1.0f, 0.7f));
                }
                case 14 -> { // slot machine
                    a.duration = 5000;
                    pings(c, 0, 70, 20, 1.2f, 0.0f, 0.3f);
                    c.add(q(1500, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.6f, 0.6f));
                    c.add(q(2100, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.8f, 0.6f));
                    c.add(q(2700, SoundEvents.EXPERIENCE_ORB_PICKUP, 2.0f, 0.6f));
                    c.add(q(3300, SoundEvents.PLAYER_LEVELUP, 1.0f, 1.0f));
                    c.add(q(3300, SoundEvents.FIREWORK_ROCKET_BLAST, 1.2f, 0.9f));
                    pings(c, 3300, 60, 16, 1.0f, 0.04f, 0.5f);
                }
                case 23 -> { // money rain
                    a.duration = 5500;
                    c.add(q(0, SoundEvents.PLAYER_LEVELUP, 1.0f, 0.8f));
                    pings(c, 100, 120, 30, 1.0f, 0.02f, 0.4f);
                }
                case 24 -> { // rocket
                    a.duration = 6000;
                    c.add(q(0, SoundEvents.FIREWORK_ROCKET_LAUNCH, 0.6f, 1.0f));
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 0.5f, 0.8f));
                    c.add(q(2200, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.9f, 1.0f));
                    c.add(q(2250, SoundEvents.FIREWORK_ROCKET_TWINKLE, 1.0f, 1.0f));
                    c.add(q(2400, SoundEvents.PLAYER_LEVELUP, 1.0f, 0.9f));
                }
                case 33 -> { // hyperspace
                    a.duration = 8500;
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 1.2f, 1.0f));
                    c.add(q(600, SoundEvents.CONDUIT_ACTIVATE, 1.0f, 1.0f));
                    c.add(q(1500, SoundEvents.END_PORTAL_SPAWN, 1.5f, 0.8f));
                    ticks(c, 2000, 250, 4, 1.0f, 0.25f);
                    boomCues(c, 3000, 1.0f);
                    c.add(q(4500, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f));
                }
                case 34 -> { // comet storm
                    a.duration = 8500;
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 1.0f, 1.0f));
                    for (int i = 0; i < 10; i++) c.add(q(300 + i * 350L, SoundEvents.FIREWORK_ROCKET_LAUNCH, 1.2f + (i % 3) * 0.1f, 0.7f));
                    c.add(q(900, SoundEvents.FIREWORK_ROCKET_TWINKLE, 1.0f, 1.0f));
                    c.add(q(1500, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f));
                    c.add(q(3000, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.0f));
                }
                case 43 -> { // ufo fleet
                    a.duration = 11000;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 1.4f, 0.8f));
                    c.add(q(300, SoundEvents.ELDER_GUARDIAN_CURSE, 1.2f, 0.8f));
                    c.add(q(600, SoundEvents.ELDER_GUARDIAN_CURSE, 1.0f, 0.8f));
                    c.add(q(800, SoundEvents.BEACON_AMBIENT, 1.2f, 1.0f));
                    ticks(c, 3800, 300, 4, 1.0f, 0.2f);
                    c.add(q(5000, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.8f, 1.0f));
                    c.add(q(5600, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.7f, 1.0f));
                    boomCues(c, 6200, 0.6f);
                }
                case 44 -> { // mothership
                    a.duration = 11000;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 0.8f, 1.0f));
                    c.add(q(800, SoundEvents.BEACON_AMBIENT, 0.8f, 1.0f));
                    c.add(q(2000, SoundEvents.CONDUIT_ACTIVATE, 0.6f, 1.0f));
                    ticks(c, 2400, 400, 6, 0.8f, 0.15f);
                    c.add(q(4800, SoundEvents.BEACON_ACTIVATE, 0.5f, 1.0f));
                    c.add(q(4800, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.6f, 2.0f));
                    boomCues(c, 6500, 0.5f);
                }
                case 53 -> { // triple nuke
                    a.duration = 11500;
                    ticks(c, 0, 300, 5, 0.6f, 0.1f);
                    boomCues(c, 1500, 0.5f);
                    boomCues(c, 3200, 0.45f);
                    boomCues(c, 4900, 0.4f);
                    c.add(q(6500, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.0f));
                }
                case 54 -> { // planet destroyer
                    a.duration = 12000;
                    c.add(q(1000, SoundEvents.BEACON_ACTIVATE, 0.7f, 1.0f));
                    c.add(q(1000, SoundEvents.CONDUIT_ACTIVATE, 0.8f, 1.0f));
                    ticks(c, 1500, 600, 4, 0.8f, 0.12f);
                    c.add(q(4000, SoundEvents.ELDER_GUARDIAN_CURSE, 0.6f, 1.0f));
                    for (int i = 0; i < 3; i++) c.add(q(4000 + i * 150L, SoundEvents.BLAZE_SHOOT, 0.5f, 1.0f));
                    c.add(q(4300, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.7f, 2.0f));
                    ticks(c, 5000, 300, 4, 1.5f, 0.1f);
                    boomCues(c, 6200, 0.5f);
                    c.add(q(8000, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.0f));
                }
                case 60, 61, 62, 63, 64 -> { // 2B city scenes
                    a.duration = 12500;
                    if (variant == 0) { blasts(c, 1200, 170, 14, 0.6f); }
                    else if (variant == 1) { for (int i = 0; i < 20; i++) c.add(q(800 + i * 200L, SoundEvents.BLAZE_SHOOT, 1.0f, 0.7f)); blasts(c, 1800, 260, 12, 0.6f); }
                    else if (variant == 2) { c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 1.0f, 0.8f)); c.add(q(800, SoundEvents.BEACON_AMBIENT, 1.0f, 1.0f)); blasts(c, 1500, 220, 16, 0.7f); }
                    else if (variant == 3) { for (int i = 0; i < 5; i++) c.add(q(1500 + i * 1000L, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.4f, 1.5f)); blasts(c, 2500, 350, 9, 0.5f); }
                    else { c.add(q(0, SoundEvents.FIREWORK_ROCKET_LAUNCH, 0.4f, 1.0f)); ticks(c, 2000, 500, 6, 0.6f, 0.1f); boomCues(c, 5200, 0.4f); }
                    boomCues(c, variant == 4 ? 6500 : 7500, 0.5f);
                }
                case 70 -> { // 3B bsod -> galaxy
                    a.duration = 13000;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 0.5f, 1.0f));
                    pings(c, 300, 700, 6, 0.5f, 0.0f, 0.8f);
                    for (int i = 0; i < 4; i++) c.add(q(2800 + i * 250L, SoundEvents.BLAZE_SHOOT, 1.6f, 0.8f));
                    c.add(q(4300, SoundEvents.BEACON_ACTIVATE, 1.0f, 1.0f));
                    c.add(q(4400, SoundEvents.CONDUIT_ACTIVATE, 1.0f, 1.0f));
                    c.add(q(4500, SoundEvents.END_PORTAL_SPAWN, 1.0f, 1.0f));
                    boomCues(c, 7800, 0.6f);
                }
                case 71 -> { // 3B bsod -> hack
                    a.duration = 12500;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 0.5f, 1.0f));
                    pings(c, 300, 700, 4, 0.5f, 0.0f, 0.8f);
                    for (int i = 0; i < 4; i++) c.add(q(3200 + i * 900L, SoundEvents.EXPERIENCE_ORB_PICKUP, 2.0f, 0.6f));
                    ticks(c, 4500, 300, 9, 1.0f, 0.1f);
                    boomCues(c, 7800, 0.6f);
                }
                case 72 -> { // 3B popups
                    a.duration = 12500;
                    pings(c, 0, 160, 40, 0.5f, 0.04f, 0.5f);
                    boomCues(c, 6500, 0.6f);
                }
                case 73 -> { // 3B galaxy collision
                    a.duration = 13000;
                    c.add(q(0, SoundEvents.BEACON_AMBIENT, 0.8f, 1.0f));
                    c.add(q(1500, SoundEvents.ENDER_DRAGON_GROWL, 0.5f, 0.8f));
                    c.add(q(3000, SoundEvents.ENDER_DRAGON_GROWL, 0.6f, 0.8f));
                    boomCues(c, 4500, 0.5f);
                    blasts(c, 4800, 300, 5, 0.7f);
                    boomCues(c, 7000, 0.8f);
                }
                case 74 -> { // 3B matrix
                    a.duration = 12500;
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 1.4f, 0.8f));
                    pings(c, 500, 250, 20, 1.5f, 0.03f, 0.4f);
                    ticks(c, 4500, 300, 6, 1.0f, 0.12f);
                    boomCues(c, 6500, 0.6f);
                }
                case 80 -> { // 4B solar supernova
                    a.duration = 14500;
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 0.6f, 1.0f));
                    c.add(q(1500, SoundEvents.CONDUIT_ACTIVATE, 0.8f, 1.0f));
                    ticks(c, 3500, 400, 4, 0.8f, 0.15f);
                    boomCues(c, 5200, 0.4f);
                    blasts(c, 5400, 300, 4, 0.7f);
                    boomCues(c, 6700, 0.6f);
                }
                case 81 -> { // 4B star chain
                    a.duration = 12500;
                    c.add(q(0, SoundEvents.BEACON_ACTIVATE, 1.0f, 0.8f));
                    blasts(c, 1200, 650, 8, 0.9f);
                    boomCues(c, 7200, 0.4f);
                }
                case 82 -> { // 4B planet collision
                    a.duration = 12500;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 0.8f, 1.0f));
                    ticks(c, 2500, 500, 4, 0.8f, 0.15f);
                    boomCues(c, 4800, 0.4f);
                    boomCues(c, 6500, 0.7f);
                }
                case 83 -> { // 4B big bang
                    a.duration = 14000;
                    c.add(q(0, SoundEvents.BEACON_AMBIENT, 0.5f, 1.0f));
                    ticks(c, 0, 700, 4, 0.5f, 0.05f);
                    boomCues(c, 2800, 0.3f);
                    blasts(c, 3000, 300, 10, 0.6f);
                    c.add(q(6300, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.0f));
                    boomCues(c, 6300, 0.6f);
                }
                case 84 -> { // 4B devour
                    a.duration = 14000;
                    c.add(q(0, SoundEvents.END_PORTAL_SPAWN, 0.5f, 1.0f));
                    c.add(q(1500, SoundEvents.ENDER_DRAGON_GROWL, 0.5f, 0.8f));
                    c.add(q(2500, SoundEvents.BEACON_AMBIENT, 0.5f, 1.0f));
                    ticks(c, 5500, 350, 5, 0.5f, 0.1f);
                    boomCues(c, 7600, 0.4f);
                }
                case 90, 91, 92, 93, 94 -> { // 5B countdown
                    a.duration = 17500;
                    c.add(q(0, SoundEvents.ELDER_GUARDIAN_CURSE, 0.7f, 1.0f));
                    c.add(q(1000, SoundEvents.BEACON_ACTIVATE, 0.6f, 1.0f));
                    ticks(c, 1000, 1500, 5, 0.8f, 0.2f);
                    for (int i = 0; i < 5; i++) c.add(q(1000 + i * 1500L, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f + i * 0.2f, 0.8f));
                    ticks(c, 7500, 250, 4, 1.6f, 0.1f);
                    boomCues(c, 8500, 0.3f);
                    boomCues(c, 8550, 0.5f);
                    blasts(c, 8700, 300, 10, 0.6f);
                    c.add(q(10000, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.0f));
                    if (variant == 1) for (int i = 0; i < 6; i++) c.add(q(1500 + i * 1100L, SoundEvents.BLAZE_SHOOT, 1.6f, 0.7f));
                    if (variant == 3) c.add(q(5000, SoundEvents.CONDUIT_ACTIVATE, 0.7f, 1.0f));
                    if (variant == 4) for (int i = 0; i < 5; i++) c.add(q(2300 + i * 1500L, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.7f, 1.2f));
                }
                default -> { return a; }
            }
            a.variant = variant;
            a.cues = sorted(c);
            return a;
        }

        Alert(String name, double amount) {
            this.name = name; this.amount = amount;
            this.tier = amount >= TIER_5B ? 9 : amount >= TIER_4B ? 8 : amount >= TIER_3B ? 7 : amount >= TIER_2B ? 6 : amount >= TIER4 ? 5 : amount >= TIER_UFO ? 4 : amount >= TIER3 ? 3 : amount >= TIER2 ? 2 : 1;
            switch (tier) {
                case 1 -> { duration = 3500; cues = new Cue[]{
                    new Cue(0, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.3f, 0.35f),
                    new Cue(120, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.8f, 0.35f)}; }
                case 2 -> { duration = 5000; cues = new Cue[]{
                    new Cue(0, SoundEvents.PLAYER_LEVELUP, 1.0f, 1.0f),
                    new Cue(200, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 0.9f),
                    new Cue(500, SoundEvents.FIREWORK_ROCKET_BLAST, 1.0f, 0.8f)}; }
                case 3 -> { duration = 8000; cues = new Cue[]{
                    new Cue(0, SoundEvents.BEACON_ACTIVATE, 0.8f, 1.0f),
                    new Cue(300, SoundEvents.ENDER_DRAGON_GROWL, 1.6f, 0.6f),
                    new Cue(600, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1.0f, 1.0f),
                    new Cue(1200, SoundEvents.PLAYER_LEVELUP, 0.7f, 1.0f),
                    new Cue(2000, SoundEvents.FIREWORK_ROCKET_BLAST, 1.2f, 1.0f),
                    new Cue(3000, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.0f)}; }
                case 4 -> { duration = 10000; cues = new Cue[]{
                    new Cue(0, SoundEvents.FIREWORK_ROCKET_LAUNCH, 0.6f, 1.0f),
                    new Cue(0, SoundEvents.ELDER_GUARDIAN_CURSE, 1.4f, 0.8f),
                    new Cue(300, SoundEvents.BEACON_AMBIENT, 1.2f, 1.0f),
                    new Cue(1500, SoundEvents.BEACON_AMBIENT, 0.8f, 1.0f),
                    new Cue(2000, SoundEvents.TNT_PRIMED, 1.0f, 0.8f),
                    new Cue(2500, SoundEvents.TNT_PRIMED, 1.2f, 0.9f),
                    new Cue(3000, SoundEvents.TNT_PRIMED, 1.4f, 1.0f),
                    new Cue(3450, SoundEvents.TNT_PRIMED, 1.6f, 1.0f),
                    new Cue(3850, SoundEvents.TNT_PRIMED, 1.8f, 1.0f),
                    new Cue(4300, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.8f, 3.0f),
                    new Cue(4300, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.7f, 1.0f),
                    new Cue(4400, SoundEvents.WITHER_SPAWN, 1.0f, 0.8f),
                    new Cue(4600, SoundEvents.FIREWORK_ROCKET_TWINKLE, 1.0f, 1.0f),
                    new Cue(5000, SoundEvents.ENDER_DRAGON_GROWL, 1.2f, 0.8f),
                    new Cue(5800, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f)}; }
                default -> { duration = 11000; cues = new Cue[]{
                    new Cue(0, SoundEvents.TNT_PRIMED, 0.5f, 1.0f),
                    new Cue(450, SoundEvents.TNT_PRIMED, 0.6f, 1.0f),
                    new Cue(900, SoundEvents.TNT_PRIMED, 0.7f, 1.0f),
                    new Cue(1300, SoundEvents.TNT_PRIMED, 0.9f, 1.0f),
                    new Cue(1700, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.5f, 3.0f),
                    new Cue(1700, SoundEvents.WITHER_SPAWN, 0.6f, 1.0f),
                    new Cue(1750, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 0.5f, 1.0f),
                    new Cue(2500, SoundEvents.ENDER_DRAGON_GROWL, 0.6f, 1.0f),
                    new Cue(4000, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.0f)}; }
            }
        }
    }

    @Override
    public void onInitializeClient() {
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> handleChat(message.getString()));
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, ts) -> handleChat(message.getString()));

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("bountyhype", "hype"),
            (g, tick) -> render(g));

        loadBoard();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, reg) -> {
            dispatcher.register(ClientCommandManager.literal("bountyhype")
                .then(ClientCommandManager.literal("debug").executes(ctx -> {
                    debug = !debug;
                    ctx.getSource().sendFeedback(Component.literal("[BountyHype] debug " + (debug ? "ON" : "OFF")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("leaderboard").executes(ctx -> {
                    showBoard(c -> ctx.getSource().sendFeedback(c));
                    return 1;
                }))
                .then(ClientCommandManager.literal("test")
                    .then(ClientCommandManager.argument("name", StringArgumentType.word())
                        .then(ClientCommandManager.argument("amount", DoubleArgumentType.doubleArg(0))
                            .executes(ctx -> {
                                queue.add(Alert.make(StringArgumentType.getString(ctx, "name"),
                                    DoubleArgumentType.getDouble(ctx, "amount"),
                                    pickVariant(DoubleArgumentType.getDouble(ctx, "amount"))));
                                return 1;
                            })
                            .then(ClientCommandManager.argument("variant", IntegerArgumentType.integer(0, 4))
                                .executes(ctx -> {
                                    queue.add(Alert.make(StringArgumentType.getString(ctx, "name"),
                                        DoubleArgumentType.getDouble(ctx, "amount"),
                                        IntegerArgumentType.getInteger(ctx, "variant")));
                                    return 1;
                                }))))));

            dispatcher.register(ClientCommandManager.literal("bounty-hype-leaderboard")
                .executes(ctx -> {
                    showBoard(c -> ctx.getSource().sendFeedback(c));
                    return 1;
                })
                .then(ClientCommandManager.literal("reset").executes(ctx -> {
                    totals.clear();
                    saveBoard();
                    ctx.getSource().sendFeedback(Component.literal("[BountyHype] leaderboard reset"));
                    return 1;
                })));
        });
    }

    static String debugLine = null;
    static long debugTime = 0;
    static String lastMsg = "";
    static long lastMsgTime = 0;

    static void handleChat(String raw) {
        String msg = raw.replaceAll("§.", "").trim();
        // ignore the exact same line arriving twice within 2s (chat + action bar)
        long nowMs = System.currentTimeMillis();
        if (msg.equals(lastMsg) && nowMs - lastMsgTime < 2000) return;
        lastMsg = msg; lastMsgTime = nowMs;
        Matcher m = BOUNTY_PATTERN.matcher(msg);
        if (!m.find()) {
            if (debug && msg.toLowerCase().contains("bounty")) {
                debugLine = msg; debugTime = nowMs;
                System.out.println("[BountyHype] no match: " + msg);
            }
            return;
        }
        double amount = parse(m.group(2), m.group(3));
        addToBoard(m.group(1), amount);
        if (amount >= TIER1) queue.add(Alert.make(m.group(1), amount, pickVariant(amount)));
    }

    static double parse(String num, String suffix) {
        double v = Double.parseDouble(num.replace(",", ""));
        return switch (suffix.toLowerCase()) {
            case "k" -> v * 1_000d;
            case "m" -> v * 1_000_000d;
            case "b" -> v * 1_000_000_000d;
            case "t" -> v * 1_000_000_000_000d;
            default -> v;
        };
    }

    // ================= RENDERING =================

    static int argb(int a, int r, int g, int b) {
        return (Math.max(0, Math.min(255, a)) << 24) | (r << 16) | (g << 8) | b;
    }

    static void circle(GuiGraphicsExtractor g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int hw = (int) Math.sqrt((double) r * r - (double) dy * dy);
            g.fill(cx - hw, cy + dy, cx + hw, cy + dy + 1, color);
        }
    }

    static void bigText(GuiGraphicsExtractor g, String text, float x, float y, float scale, int color) {
        Minecraft mc = Minecraft.getInstance();
        int tw = mc.font.width(text);
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        g.text(mc.font, Component.literal(text), -tw / 2, 0, color, true);
        g.pose().popMatrix();
    }

    static String money(double v) { return String.format("$%,.0f", v); }

    static void render(GuiGraphicsExtractor g) {
        long now = System.currentTimeMillis();
        if (debug && debugLine != null && now - debugTime < 8000) {
            g.text(Minecraft.getInstance().font, Component.literal("[BountyHype] no match: " + debugLine), 4, 4, 0xFFFFFF55, true);
        }
        if (current == null) {
            current = queue.poll();
            if (current == null) return;
            current.start = now;
        }
        Alert a = current;
        long t = now - a.start;
        if (t > a.duration) { current = null; return; }

        Minecraft mc = Minecraft.getInstance();
        while (a.nextCue < a.cues.length && t >= a.cues[a.nextCue].ms()) {
            Cue c = a.cues[a.nextCue++];
            mc.getSoundManager().play(SimpleSoundInstance.forUI(c.sound(), c.pitch(), c.vol()));
        }

        int w = g.guiWidth(), h = g.guiHeight();
        float fadeOut = (float) Math.min(1.0, (a.duration - t) / 700.0);
        if (a.variant > 0 || a.tier >= 6) { rare(g, a, t, w, h, fadeOut); return; }
        switch (a.tier) {
            case 1 -> small(g, a, t, w, fadeOut);
            case 2 -> medium(g, a, t, w, fadeOut);
            case 3 -> galaxy(g, a, t, w, h, fadeOut);
            case 4 -> ufo(g, a, t, w, h, fadeOut);
            default -> nuke(g, a, t, w, h, fadeOut);
        }
    }

    static void small(GuiGraphicsExtractor g, Alert a, long t, int w, float fade) {
        float slide = (float) Math.min(1.0, t / 250.0);
        int y = (int) (-40 + slide * 60);
        int al = (int) (200 * fade);
        g.fill(w / 2 - 110, y, w / 2 + 110, y + 32, argb(al, 15, 15, 25));
        g.fill(w / 2 - 110, y, w / 2 - 108, y + 32, argb((int) (255 * fade), 80, 220, 120));
        bigText(g, a.name, w / 2f, y + 6, 1.0f, argb((int) (255 * fade), 255, 255, 255));
        bigText(g, "+" + money(a.amount), w / 2f, y + 18, 1.0f, argb((int) (255 * fade), 90, 255, 130));
    }

    static void medium(GuiGraphicsExtractor g, Alert a, long t, int w, float fade) {
        float slide = (float) Math.min(1.0, t / 250.0);
        int y = (int) (-70 + slide * 100);
        float pulse = 1f + 0.06f * (float) Math.sin(t / 90.0);
        int al = (int) (220 * fade);
        g.fill(w / 2 - 150, y, w / 2 + 150, y + 56, argb(al, 25, 18, 5));
        int gold = argb((int) (255 * fade), 255, 200, 40);
        g.fill(w / 2 - 150, y, w / 2 + 150, y + 2, gold);
        g.fill(w / 2 - 150, y + 54, w / 2 + 150, y + 56, gold);
        bigText(g, a.name, w / 2f, y + 8, 1.6f, argb((int) (255 * fade), 255, 255, 255));
        bigText(g, "+" + money(a.amount), w / 2f, y + 30, 1.9f * pulse, gold);
    }

    static void galaxy(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        float fadeIn = (float) Math.min(1.0, t / 500.0);
        float k = Math.min(fade, fadeIn);
        g.fill(0, 0, w, h, argb((int) (235 * k), 3, 0, 15));

        Random rnd = new Random(42);
        for (int i = 0; i < 160; i++) {
            int x = rnd.nextInt(w), y = rnd.nextInt(h);
            double tw = 0.5 + 0.5 * Math.sin(t / 250.0 + i);
            int s = rnd.nextInt(3) == 0 ? 2 : 1;
            g.fill(x, y, x + s, y + s, argb((int) (255 * k * tw), 255, 255, 255));
        }

        int cx = w / 2, cy = h / 2;
        double maxR = Math.min(w, h) * 0.55 * Math.min(1.0, t / 900.0 + 0.2);
        double spin = t * 0.0006;
        for (int arm = 0; arm < 4; arm++) {
            for (int i = 0; i < 140; i++) {
                double f = i / 140.0;
                double r = f * maxR;
                double ang = arm * Math.PI / 2 + r * 0.035 + spin;
                int x = (int) (cx + Math.cos(ang) * r * 1.6);
                int y = (int) (cy + Math.sin(ang) * r * 0.7);
                int rr = (int) (120 + 135 * f), gg = (int) (60 + 60 * (1 - f)), bb = (int) (255 - 100 * f);
                int s = 1 + (i % 7 == 0 ? 2 : (i % 3 == 0 ? 1 : 0));
                g.fill(x, y, x + s, y + s, argb((int) (230 * k * (1 - f * 0.5)), rr, gg, bb));
            }
        }
        circle(g, cx, cy, 26, argb((int) (60 * k), 200, 150, 255));
        circle(g, cx, cy, 14, argb((int) (110 * k), 255, 220, 255));
        circle(g, cx, cy, 6, argb((int) (255 * k), 255, 255, 255));

        float pulse = 1f + 0.07f * (float) Math.sin(t / 120.0);
        int al = (int) (255 * k);
        bigText(g, "GALACTIC BOUNTY!", cx, cy - 78, 2.0f, argb(al, 190, 150, 255));
        bigText(g, a.name, cx, cy - 50, 3.0f * pulse, argb(al, 255, 255, 255));
        bigText(g, "+" + money(a.amount), cx, cy + 62, 3.6f * pulse, argb(al, 255, 215, 60));
    }


    static void ellipse(GuiGraphicsExtractor g, int cx, int cy, int rx, int ry, int color) {
        for (int dy = -ry; dy <= ry; dy++) {
            int hw = (int) (rx * Math.sqrt(1.0 - (double) dy * dy / ((double) ry * ry)));
            g.fill(cx - hw, cy + dy, cx + hw, cy + dy + 1, color);
        }
    }

    static void ufoShip(GuiGraphicsExtractor g, int x, int y, long t, float fade) {
        int al = (int) (255 * fade);
        ellipse(g, x, y + 12, 52, 12, argb(al, 70, 75, 95));
        ellipse(g, x, y, 90, 18, argb(al, 150, 160, 185));
        ellipse(g, x, y - 6, 70, 7, argb(al, 200, 210, 230));
        ellipse(g, x, y - 18, 34, 22, argb((int) (210 * fade), 120, 230, 255));
        ellipse(g, x - 10, y - 26, 10, 7, argb((int) (230 * fade), 230, 255, 255));
        for (int i = 0; i < 7; i++) {
            int lx = x - 72 + i * 24, ly = y + 4;
            int ph = (int) ((t / 110 + i) % 3);
            int c = ph == 0 ? argb(al, 255, 60, 60) : ph == 1 ? argb(al, 255, 230, 60) : argb(al, 80, 255, 120);
            g.fill(lx - 3, ly - 2, lx + 3, ly + 3, c);
        }
    }

    static void ufo(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        Minecraft mc = Minecraft.getInstance();
        int cx = w / 2, cy = h / 2;
        long boom = 4300;

        // whole-scene shake while hovering and right after the blast
        float sx = 0, sy = 0;
        if (t >= 3300 && t < boom) {
            float amp = 4f + 10f * (t - 3300) / 1000f;
            sx = (float) ((Math.random() - 0.5) * amp); sy = (float) ((Math.random() - 0.5) * amp);
        } else if (t >= boom && t < boom + 900) {
            float amp = 16f * (1f - (t - boom) / 900f);
            sx = (float) ((Math.random() - 0.5) * amp); sy = (float) ((Math.random() - 0.5) * amp);
        }
        g.pose().pushMatrix();
        g.pose().translate(sx, sy);
        g.fill(-20, -20, w + 20, h + 20, argb((int) (130 * Math.min(1.0, t / 600.0) * fade), 0, 5, 20));

        if (t < boom) {
            double fly = Math.min(1.0, t / 2000.0);
            double ease = 1 - Math.pow(1 - fly, 3);
            int x = (int) (-100 + (cx + 100) * ease);
            int y = (int) (30 + (cy - 30) * ease + (1 - ease) * Math.sin(t / 120.0) * 25);
            int ux = x, uy = y;
            if (t >= 2000) {
                double sh = (t - 2000) / 2300.0;
                double amp = 2 + 16 * sh;
                ux = cx + (int) ((Math.random() - 0.5) * amp);
                uy = cy + (int) ((Math.random() - 0.5) * amp);
            }
            if (t >= 1500) { // tractor beam
                int bh = h - uy;
                for (int i = 0; i < bh; i += 2) {
                    int half = 14 + i / 6;
                    g.fill(ux - half, uy + 14 + i, ux + half, uy + 16 + i, argb((int) (45 * fade), 120, 255, 150));
                }
            }
            ufoShip(g, ux, uy, t, fade);
            if (t < 2000 && (t / 150) % 2 == 0) {
                bigText(g, "UFO INCOMING", cx, 20, 2.0f, argb((int) (255 * fade), 120, 255, 150));
            }
            if (t >= 2000) {
                bigText(g, "!!! WARNING !!!", cx, 20, 2.0f, argb((int) (255 * fade), 255, 70, 70));
            }
            g.pose().popMatrix();
            return;
        }

        long e = t - boom;
        // fireball
        float decay = (float) Math.max(0.0, 1.0 - e / 1800.0);
        int fr = (int) Math.min(150, 25 + e * 0.3);
        circle(g, cx, cy, fr, argb((int) (210 * decay * fade), 255, 90, 15));
        circle(g, cx, cy, (int) (fr * 0.72), argb((int) (230 * decay * fade), 255, 170, 40));
        circle(g, cx, cy, (int) (fr * 0.4), argb((int) (255 * decay * fade), 255, 245, 190));

        // debris
        Random rnd = new Random(7);
        for (int i = 0; i < 60; i++) {
            double ang = rnd.nextDouble() * Math.PI * 2;
            double spd = 0.12 + rnd.nextDouble() * 0.45;
            int size = 3 + rnd.nextInt(4);
            int kind = rnd.nextInt(3);
            double dx = Math.cos(ang) * spd * e;
            double dy = Math.sin(ang) * spd * e + 0.00025 * e * e;
            float da = (float) Math.max(0.0, 1.0 - e / 3500.0) * fade;
            int c = kind == 0 ? argb((int) (255 * da), 150, 160, 185)
                  : kind == 1 ? argb((int) (255 * da), 90, 255, 130) : argb((int) (255 * da), 255, 150, 40);
            g.fill((int) (cx + dx), (int) (cy + dy), (int) (cx + dx) + size, (int) (cy + dy) + size, c);
        }

        // shockwave
        double rad = e * 0.8;
        if (rad < w) {
            int ra = (int) (200 * fade * Math.max(0, 1 - rad / (w * 0.9)));
            for (int i = 0; i < 360; i += 3) {
                double ang = Math.toRadians(i);
                int x = (int) (cx + Math.cos(ang) * rad * 1.3);
                int y = (int) (cy + Math.sin(ang) * rad * 0.8);
                g.fill(x, y, x + 3, y + 3, argb(ra, 200, 255, 220));
            }
        }

        // big name
        if (e > 500) {
            float ta = (float) Math.min(1.0, (e - 500) / 500.0) * fade;
            int tal = (int) (255 * ta);
            float pulse = 1f + 0.05f * (float) Math.sin(t / 100.0);
            float nameScale = Math.min(5.5f, w * 0.9f / Math.max(1, mc.font.width(a.name)));
            bigText(g, "UFO DESTROYED BY", cx, cy - 78, 1.8f, argb(tal, 120, 255, 150));
            bigText(g, a.name, cx + 3, cy - 40 + 3, nameScale * pulse, argb(tal, 0, 40, 10));
            bigText(g, a.name, cx, cy - 40, nameScale * pulse, argb(tal, 255, 255, 255));
            bigText(g, "+" + money(a.amount), cx, cy + 40, 3.2f * pulse, argb(tal, 255, 215, 60));
        }
        g.pose().popMatrix();

        if (e < 700) {
            g.fill(0, 0, w, h, argb((int) (255 * (1 - e / 700.0)), 255, 255, 255));
        }
    }


    // ================= LEADERBOARD =================

    static final Map<String, Double> totals = new ConcurrentHashMap<>();

    static Path boardFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("bountyhype-leaderboard.txt");
    }

    static void loadBoard() {
        try {
            Path p = boardFile();
            if (!Files.exists(p)) return;
            for (String line : Files.readAllLines(p)) {
                int i = line.lastIndexOf('=');
                if (i > 0) totals.put(line.substring(0, i), Double.parseDouble(line.substring(i + 1)));
            }
        } catch (Exception ex) { ex.printStackTrace(); }
    }

    static void saveBoard() {
        try {
            List<String> lines = new ArrayList<>();
            for (Map.Entry<String, Double> en : totals.entrySet()) lines.add(en.getKey() + "=" + en.getValue());
            Files.write(boardFile(), lines);
        } catch (Exception ex) { ex.printStackTrace(); }
    }

    static void addToBoard(String name, double amount) {
        totals.merge(name, amount, Double::sum);
        saveBoard();
    }

    static String shortMoney(double v) {
        double x; String suf;
        if (v >= 1e12) { x = v / 1e12; suf = "T"; }
        else if (v >= 1e9) { x = v / 1e9; suf = "B"; }
        else if (v >= 1e6) { x = v / 1e6; suf = "M"; }
        else if (v >= 1e3) { x = v / 1e3; suf = "K"; }
        else { x = v; suf = ""; }
        String s = String.format("%.2f", x);
        if (s.endsWith(".00")) s = s.substring(0, s.length() - 3);
        else if (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        return "$" + s + suf;
    }

    static void showBoard(java.util.function.Consumer<Component> out) {
        List<Map.Entry<String, Double>> list = new ArrayList<>(totals.entrySet());
        list.sort((x, y) -> Double.compare(y.getValue(), x.getValue()));
        out.accept(Component.literal("\u00a76\u00a7l=== Bounty Leaderboard ==="));
        if (list.isEmpty()) { out.accept(Component.literal("\u00a77No donations recorded yet.")); return; }
        String[] medal = {"\u00a76", "\u00a77", "\u00a7c"};
        double total = 0;
        for (Map.Entry<String, Double> en : list) total += en.getValue();
        for (int i = 0; i < Math.min(10, list.size()); i++) {
            Map.Entry<String, Double> en = list.get(i);
            String col = i < 3 ? medal[i] : "\u00a7f";
            out.accept(Component.literal(col + "#" + (i + 1) + " \u00a7f" + en.getKey()
                + " \u00a78- \u00a7a" + shortMoney(en.getValue()) + " \u00a78(" + money(en.getValue()) + ")"));
        }
        out.accept(Component.literal("\u00a77Total donated: \u00a7a" + shortMoney(total)
            + " \u00a77from " + list.size() + " donor" + (list.size() == 1 ? "" : "s")));
    }

    // ================= RARE ANIMATIONS =================

    static int pickVariant(double amount) {
        double r = Math.random();
        if (amount >= 2_000_000_000d) return r < 0.40 ? 0 : r < 0.55 ? 1 : r < 0.70 ? 2 : r < 0.85 ? 3 : 4;  // billions: every one is wild
        return r < 0.62 ? 0 : r < 0.76 ? 1 : r < 0.90 ? 2 : r < 0.95 ? 3 : 4;  // 3 & 4 are the extra-rare ones
    }

    static void pings(List<Cue> c, long start, long step, int n, float p0, float dp, float vol) {
        for (int i = 0; i < n; i++) c.add(q(start + i * step, SoundEvents.EXPERIENCE_ORB_PICKUP, p0 + dp * i, vol));
    }

    static void ticks(List<Cue> c, long start, long step, int n, float p0, float dp) {
        for (int i = 0; i < n; i++) c.add(q(start + i * step, SoundEvents.TNT_PRIMED, p0 + dp * i, 1.0f));
    }

    static void blasts(List<Cue> c, long start, long step, int n, float p) {
        for (int i = 0; i < n; i++) c.add(q(start + i * step, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, p + (i % 3) * 0.1f, 1.0f));
    }

    static void boomCues(List<Cue> c, long at, float p) {
        c.add(q(at, SoundEvents.LIGHTNING_BOLT_THUNDER, p, 3.0f));
        c.add(q(at, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, p + 0.1f, 1.0f));
        c.add(q(at + 50, SoundEvents.WITHER_SPAWN, p + 0.2f, 1.0f));
        c.add(q(at + 600, SoundEvents.ENDER_DRAGON_GROWL, p + 0.1f, 0.9f));
    }

    static Cue q(long ms, SoundEvent s, float p, float v) { return new Cue(ms, s, p, v); }

    static Cue[] sorted(List<Cue> l) {
        l.sort(Comparator.comparingLong(Cue::ms));
        return l.toArray(new Cue[0]);
    }

    static final int[][] FIRE = {{255, 90, 15}, {255, 170, 40}, {255, 245, 190}, {255, 60, 30}};
    static final int[][] RAINBOW = {{255, 80, 80}, {255, 200, 50}, {90, 255, 120}, {80, 200, 255}, {200, 100, 255}, {255, 120, 200}};
    static final int[][] SPACE = {{180, 140, 255}, {120, 220, 255}, {255, 255, 255}, {255, 150, 220}};
    static final int[][] DEBRIS = {{150, 160, 185}, {90, 255, 130}, {255, 150, 40}, {255, 230, 150}};
    static final int[][] ROCK = {{255, 120, 30}, {90, 80, 80}, {255, 220, 120}, {60, 50, 50}};

    static void particles(GuiGraphicsExtractor g, float cx, float cy, long e, long seed, int n, double spdMin, double spdMax,
                          double grav, double life, int[][] pal, float fade, int sizeMax) {
        if (e < 0) return;
        Random r = new Random(seed);
        for (int i = 0; i < n; i++) {
            double ang = r.nextDouble() * Math.PI * 2;
            double spd = spdMin + r.nextDouble() * (spdMax - spdMin);
            int sz = 2 + r.nextInt(sizeMax);
            int[] c = pal[r.nextInt(pal.length)];
            double al = 1.0 - e / life;
            if (al <= 0) continue;
            int x = (int) (cx + Math.cos(ang) * spd * e);
            int y = (int) (cy + Math.sin(ang) * spd * e + grav * e * e);
            g.fill(x, y, x + sz, y + sz, argb((int) (255 * al * fade), c[0], c[1], c[2]));
        }
    }

    static void line(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int th, int color) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (steps == 0) steps = 1;
        for (int i = 0; i <= steps; i += 2) {
            int x = x0 + (x1 - x0) * i / steps, y = y0 + (y1 - y0) * i / steps;
            g.fill(x - th, y - th, x + th + 1, y + th + 1, color);
        }
    }

    static void ring(GuiGraphicsExtractor g, int cx, int cy, double rad, double xs, double ys, int alpha, int r, int gr, int b) {
        if (rad <= 0 || alpha <= 0) return;
        for (int i = 0; i < 360; i += 3) {
            double ang = Math.toRadians(i);
            int x = (int) (cx + Math.cos(ang) * rad * xs), y = (int) (cy + Math.sin(ang) * rad * ys);
            g.fill(x, y, x + 3, y + 3, argb(alpha, r, gr, b));
        }
    }

    static void flash(GuiGraphicsExtractor g, int w, int h, long e, double dur) {
        if (e >= 0 && e < dur) g.fill(0, 0, w, h, argb((int) (255 * (1 - e / dur)), 255, 255, 255));
    }

    static void shake(GuiGraphicsExtractor g, float amp) {
        g.pose().pushMatrix();
        g.pose().translate((float) ((Math.random() - 0.5) * amp), (float) ((Math.random() - 0.5) * amp));
    }

    static void unshake(GuiGraphicsExtractor g) { g.pose().popMatrix(); }

    static void bolt(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, long seed, int th, float alpha) {
        Random r = new Random(seed);
        int segs = 16, px = x0, py = y0;
        for (int i = 1; i <= segs; i++) {
            int nx = x0 + (x1 - x0) * i / segs + (i == segs ? 0 : r.nextInt(41) - 20);
            int ny = y0 + (y1 - y0) * i / segs;
            line(g, px, py, nx, ny, th + 3, argb((int) (70 * alpha), 80, 150, 255));
            line(g, px, py, nx, ny, th, argb((int) (255 * alpha), 255, 255, 255));
            px = nx; py = ny;
        }
    }

    static void nameCard(GuiGraphicsExtractor g, Alert a, int cx, int cy, int w, float ta, long t, String top, int r, int gr, int b) {
        Minecraft mc = Minecraft.getInstance();
        int tal = (int) (255 * Math.max(0f, Math.min(1f, ta)));
        float pulse = 1f + 0.05f * (float) Math.sin(t / 100.0);
        float ns = Math.min(5.5f, w * 0.9f / Math.max(1, mc.font.width(a.name)));
        bigText(g, top, cx, cy - 78, 1.8f, argb(tal, r, gr, b));
        bigText(g, a.name, cx + 3, cy - 40 + 3, ns * pulse, argb(tal, 0, 0, 0));
        bigText(g, a.name, cx, cy - 40, ns * pulse, argb(tal, 255, 255, 255));
        bigText(g, "+" + money(a.amount), cx, cy + 40, 3.2f * pulse, argb(tal, 255, 215, 60));
    }

    static void rare(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        switch (a.tier * 10 + a.variant) {
            case 11 -> coinShower(g, a, t, w, h, fade);
            case 12 -> confetti(g, a, t, w, h, fade);
            case 21 -> fireworkShow(g, a, t, w, h, fade);
            case 22 -> lightning(g, a, t, w, h, fade);
            case 31 -> supernova(g, a, t, w, h, fade);
            case 32 -> blackHole(g, a, t, w, h, fade);
            case 41 -> ufoLaser(g, a, t, w, h, fade);
            case 42 -> ufoCrash(g, a, t, w, h, fade);
            case 51 -> meteor(g, a, t, w, h, fade);
            case 52 -> orbital(g, a, t, w, h, fade);
            case 13 -> piggy(g, a, t, w, h, fade);
            case 14 -> slot(g, a, t, w, h, fade);
            case 23 -> moneyRain(g, a, t, w, h, fade);
            case 24 -> rocket(g, a, t, w, h, fade);
            case 33 -> hyperspace(g, a, t, w, h, fade);
            case 34 -> comets(g, a, t, w, h, fade);
            case 43 -> fleet(g, a, t, w, h, fade);
            case 44 -> mothership(g, a, t, w, h, fade);
            case 53 -> tripleNuke(g, a, t, w, h, fade);
            case 54 -> planetKiller(g, a, t, w, h, fade);
            case 60, 61, 62, 63, 64 -> cityScene(g, a, t, w, h, fade, a.variant);
            case 70 -> bsodGalaxy(g, a, t, w, h, fade);
            case 71 -> bsodHack(g, a, t, w, h, fade);
            case 72 -> popups(g, a, t, w, h, fade);
            case 73 -> galaxyCollision(g, a, t, w, h, fade);
            case 74 -> matrixOverload(g, a, t, w, h, fade);
            case 80 -> solar(g, a, t, w, h, fade);
            case 81 -> starChain(g, a, t, w, h, fade);
            case 82 -> planetCollision(g, a, t, w, h, fade);
            case 83 -> bigBang(g, a, t, w, h, fade);
            case 84 -> devour(g, a, t, w, h, fade);
            case 90, 91, 92, 93, 94 -> countdownScene(g, a, t, w, h, fade, a.variant);
            default -> { }
        }
    }

    // ---- $1M rare A: coin shower
    static void coinShower(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        Random r = new Random(11);
        for (int i = 0; i < 45; i++) {
            int x = r.nextInt(w);
            long delay = r.nextInt(2000);
            double spd = 0.12 + r.nextDouble() * 0.2;
            if (t < delay) continue;
            int y = (int) (-10 + (t - delay) * spd);
            if (y > h) continue;
            int cw = 2 + (int) (Math.abs(Math.sin((t + i * 37) / 90.0)) * 5);
            g.fill(x, y, x + cw, y + 7, argb((int) (255 * fade), 255, 200, 40));
            g.fill(x, y, x + cw, y + 2, argb((int) (255 * fade), 255, 245, 150));
        }
        small(g, a, t, w, fade);
    }

    // ---- $1M rare B: confetti cannons
    static void confetti(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        for (int k = 0; k < 2; k++) {
            long e = t - k * 900L;
            if (e < 0) continue;
            Random r = new Random(40 + k);
            for (int i = 0; i < 80; i++) {
                boolean left = i % 2 == 0;
                double ang = -1.35 + r.nextDouble() * 0.75;
                if (!left) ang = Math.PI - ang;
                double spd = 0.25 + r.nextDouble() * 0.4;
                int[] c = RAINBOW[r.nextInt(RAINBOW.length)];
                double al = 1 - e / 2800.0;
                if (al <= 0) continue;
                double x0 = left ? 0 : w, y0 = h;
                int x = (int) (x0 + Math.cos(ang) * spd * e);
                int y = (int) (y0 + Math.sin(ang) * spd * e + 0.0004 * e * e);
                int cw = 2 + (int) (Math.abs(Math.sin((t + i * 53) / 70.0)) * 3);
                g.fill(x, y, x + cw, y + 5, argb((int) (255 * al * fade), c[0], c[1], c[2]));
            }
        }
        small(g, a, t, w, fade);
    }

    // ---- $10M rare A: firework show
    static void fireworkShow(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        g.fill(0, 0, w, h, argb((int) (130 * Math.min(1.0, t / 500.0) * fade), 0, 5, 25));
        for (int i = 0; i < 6; i++) {
            long e = t - (300 + i * 750L);
            if (e < 0) continue;
            Random r = new Random(60 + i);
            int tx = (int) (w * (0.15 + 0.7 * r.nextDouble())), ty = (int) (h * (0.3 + 0.35 * r.nextDouble()));
            if (e < 600) {
                double p = e / 600.0;
                int x = (int) (w / 2 + (tx - w / 2) * p), y = (int) (h + (ty - h) * p);
                g.fill(x - 1, y, x + 2, y + 6, argb((int) (255 * fade), 255, 220, 120));
                g.fill(x - 1, y + 6, x + 2, y + 14, argb((int) (120 * fade), 255, 140, 40));
            } else {
                particles(g, tx, ty, e - 600, 500 + i, 50, 0.04, 0.2, 0.00012, 1800, RAINBOW, fade, 3);
            }
        }
        medium(g, a, t, w, fade);
    }

    // ---- $10M rare B: lightning storm
    static void lightning(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        double flick = 0.5 + 0.5 * Math.sin(t / 80.0);
        g.fill(0, 0, w, h, argb((int) ((90 + 30 * flick) * fade), 5, 8, 30));
        long[] st = {300, 1100, 1900, 2600, 3200};
        for (int i = 0; i < st.length; i++) {
            long e = t - st[i];
            if (e < 0 || e >= 350) continue;
            float al = 1f - e / 350f;
            boolean fin = i == 4;
            int x0 = fin ? cx : (int) (w * (0.15 + 0.7 * new Random(80 + i).nextDouble()));
            int x1 = fin ? cx : x0 + (new Random(90 + i).nextInt(61) - 30);
            bolt(g, x0, 0, x1, fin ? cy + 30 : (int) (h * 0.7), 70 + i, fin ? 3 : 1, al * fade);
            g.fill(0, 0, w, h, argb((int) ((fin ? 200 : 90) * al * fade), 255, 255, 255));
        }
        if (t >= 3200) {
            long e = t - 3200;
            if (e > 300) nameCard(g, a, cx, cy, w, (float) Math.min(1.0, (e - 300) / 500.0) * fade, t, "LIGHTNING STRIKE!", 120, 190, 255);
        }
    }

    // ---- $100M rare A: supernova
    static void supernova(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        float in = (float) Math.min(1.0, t / 500.0);
        g.fill(0, 0, w, h, argb((int) (235 * in * fade), 3, 0, 15));
        Random rs = new Random(42);
        for (int i = 0; i < 160; i++) {
            int x = rs.nextInt(w), y = rs.nextInt(h);
            double tw = 0.5 + 0.5 * Math.sin(t / 250.0 + i);
            g.fill(x, y, x + 1, y + 1, argb((int) (255 * in * tw * fade), 255, 255, 255));
        }
        long boom = 3000;
        if (t < boom) {
            double p = t / 3000.0;
            int r0 = (int) (4 + 14 * p + 2 * Math.sin(t / 60.0));
            circle(g, cx, cy, r0 * 3, argb((int) (60 * fade), 190, 140, 255));
            circle(g, cx, cy, r0 * 2, argb((int) (110 * fade), 220, 190, 255));
            circle(g, cx, cy, r0, argb((int) (255 * fade), 255, 255, 255));
            double maxD = Math.min(w, h) * 0.55;
            for (int i = 0; i < 30; i++) {
                double ang = i * (Math.PI * 2 / 30);
                double d = (1 - ((t + i * 53) % 900) / 900.0) * maxD;
                int x = (int) (cx + Math.cos(ang) * d * 1.5), y = (int) (cy + Math.sin(ang) * d * 0.8);
                g.fill(x, y, x + 2, y + 2, argb((int) (220 * fade), 120, 220, 255));
            }
            if ((t / 200) % 2 == 0) bigText(g, "STAR COLLAPSING...", cx, 20, 2.0f, argb((int) (255 * fade), 190, 150, 255));
            return;
        }
        long e = t - boom;
        shake(g, e < 900 ? 16f * (1f - e / 900f) : 0f);
        float decay = (float) Math.max(0.0, 1.0 - e / 3500.0);
        circle(g, cx, cy, (int) Math.min(220, 20 + e * 0.25), argb((int) (120 * decay * fade), 180, 100, 255));
        circle(g, cx, cy, (int) Math.min(120, 10 + e * 0.18), argb((int) (200 * decay * fade), 255, 200, 255));
        for (int rg = 0; rg < 3; rg++) {
            double rad = Math.max(0, (e - rg * 300) * 0.7);
            if (rad <= 0 || rad > w) continue;
            int ra = (int) (220 * fade * Math.max(0, 1 - rad / (w * 0.9)));
            int[] c = SPACE[rg];
            ring(g, cx, cy, rad, 1.4, 0.8, ra, c[0], c[1], c[2]);
        }
        particles(g, cx, cy, e, 5, 120, 0.05, 0.5, 0.0, 3500, SPACE, fade, 4);
        if (e > 600) nameCard(g, a, cx, cy, w, (float) Math.min(1.0, (e - 600) / 600.0) * fade, t, "SUPERNOVA!", 200, 150, 255);
        unshake(g);
        flash(g, w, h, e, 1000);
    }

    // ---- $100M rare B: black hole
    static void blackHole(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        float in = (float) Math.min(1.0, t / 500.0);
        g.fill(0, 0, w, h, argb((int) (240 * in * fade), 0, 0, 6));
        Random rs = new Random(42);
        for (int i = 0; i < 150; i++) {
            int x0 = rs.nextInt(w), y0 = rs.nextInt(h);
            double sc = Math.max(0.04, 1 - (t / 9000.0) * (0.5 + (i % 5) * 0.12));
            int x = (int) (cx + (x0 - cx) * sc), y = (int) (cy + (y0 - cy) * sc);
            double tw = 0.5 + 0.5 * Math.sin(t / 200.0 + i);
            g.fill(x, y, x + 1, y + 1, argb((int) (255 * in * tw * fade), 255, 255, 255));
        }
        long boom = 5000;
        double R = Math.min(w, h) * 0.5;
        float shk = 0f;
        if (t > 4300 && t < 5800) shk = t < 5000 ? 3f + (t - 4300) / 70f : 10f * (1f - (t - 5000) / 800f);
        shake(g, shk);
        for (int i = 0; i < 240; i++) {
            double f = 1 - ((t * 0.0003 + i * 0.0137) % 1.0);
            double r = R * f;
            double ang = i * 2.399 + t * 0.002 * (1.5 + 2 * (1 - f));
            int x = (int) (cx + Math.cos(ang) * r * 1.8), y = (int) (cy + Math.sin(ang) * r * 0.45);
            int[] c = f < 0.3 ? new int[]{255, 240, 200} : f < 0.6 ? new int[]{255, 150, 50} : new int[]{150, 110, 255};
            int s = f < 0.3 ? 3 : 2;
            g.fill(x, y, x + s, y + s, argb((int) (240 * fade * Math.min(1f, in)), c[0], c[1], c[2]));
        }
        int hr = (int) (20 + 8 * Math.min(1.0, t / 5000.0));
        circle(g, cx, cy, hr + 6, argb((int) (120 * fade), 255, 200, 120));
        circle(g, cx, cy, hr, argb((int) (255 * fade), 0, 0, 0));
        if (t < boom) {
            if ((t / 220) % 2 == 0) bigText(g, "SINGULARITY DETECTED...", cx, 20, 2.0f, argb((int) (255 * fade), 180, 140, 255));
        } else {
            long e = t - boom;
            double jf = Math.max(0, 1 - e / 2500.0);
            int jw = (int) ((14 + 10 * Math.sin(e / 40.0)) * jf);
            g.fill(cx - jw * 3, 0, cx + jw * 3, h, argb((int) (60 * jf * fade), 120, 200, 255));
            g.fill(cx - jw, 0, cx + jw, h, argb((int) (200 * jf * fade), 210, 240, 255));
            g.fill(cx - jw / 3, 0, cx + jw / 3, h, argb((int) (255 * jf * fade), 255, 255, 255));
            particles(g, cx, cy, e, 9, 80, 0.04, 0.4, 0.0, 3000, SPACE, fade, 3);
            if (e > 600) nameCard(g, a, cx, cy, w, (float) Math.min(1.0, (e - 600) / 600.0) * fade, t, "EVENT HORIZON!", 190, 140, 255);
        }
        unshake(g);
        if (t >= boom) flash(g, w, h, t - boom, 500);
    }

    // ---- $500M rare A: mothership laser barrage
    static void ufoLaser(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2;
        g.fill(0, 0, w, h, argb((int) (130 * Math.min(1.0, t / 600.0) * fade), 0, 5, 20));
        long boom = 6000;
        int uy0 = (int) (h * 0.22);
        double fly = Math.min(1.0, t / 1500.0);
        double ease = 1 - Math.pow(1 - fly, 3);
        int ux = (int) (-100 + (cx + 100) * ease);
        int uy = (int) (uy0 + (1 - ease) * 40 + Math.sin(t / 200.0) * 4);
        if (t >= 1500 && t < boom) {
            for (int k = 0; k < 12; k++) {
                long e = t - (1500 + k * 260L);
                if (e < 0 || e > 600) continue;
                Random r = new Random(100 + k);
                int tx = (int) (w * (0.08 + 0.84 * r.nextDouble())), ty = (int) (h * (0.78 + 0.15 * r.nextDouble()));
                if (e < 220) {
                    line(g, ux, uy + 16, tx, ty, 3, argb((int) (70 * fade), 255, 60, 60));
                    line(g, ux, uy + 16, tx, ty, 1, argb((int) (255 * fade), 255, 230, 230));
                }
                double ia = Math.max(0, 1 - e / 600.0);
                circle(g, tx, ty, (int) (8 + e * 0.06), argb((int) (230 * ia * fade), 255, 150, 40));
                particles(g, tx, ty, e, 300 + k, 14, 0.03, 0.18, 0.0003, 600, FIRE, fade, 3);
            }
        }
        float amp = 0f;
        if (t >= 5200 && t < boom) amp = 4f + (t - 5200) / 60f;
        else if (t >= boom && t < boom + 900) amp = 16f * (1f - (t - boom) / 900f);
        shake(g, amp);
        if (t < boom) {
            int ox = t >= 5200 ? (int) ((Math.random() - 0.5) * (4 + (t - 5200) / 40.0)) : 0;
            ufoShip(g, ux + ox, uy, t, fade);
            if (t >= 5200 && (t / 100) % 2 == 0) g.fill(0, 0, w, h, argb((int) (50 * fade), 255, 60, 60));
            String msg = t < 1500 ? "UFO INCOMING" : t < 5200 ? "MOTHERSHIP ATTACK!" : "!!! CRITICAL OVERLOAD !!!";
            bigText(g, msg, cx, 6, 2.0f, t < 5200 ? argb((int) (255 * fade), 120, 255, 150) : argb((int) (255 * fade), 255, 70, 70));
        } else {
            long e = t - boom;
            float decay = (float) Math.max(0.0, 1.0 - e / 2200.0);
            int fr = (int) Math.min(150, 25 + e * 0.3);
            circle(g, cx, uy0, fr, argb((int) (210 * decay * fade), 255, 90, 15));
            circle(g, cx, uy0, (int) (fr * 0.7), argb((int) (230 * decay * fade), 255, 170, 40));
            circle(g, cx, uy0, (int) (fr * 0.4), argb((int) (255 * decay * fade), 255, 245, 190));
            particles(g, cx, uy0, e, 7, 60, 0.12, 0.57, 0.00025, 3500, DEBRIS, fade, 4);
            ring(g, cx, uy0, e * 0.8, 1.3, 0.8, (int) (200 * fade * Math.max(0, 1 - e * 0.8 / (w * 0.9))), 200, 255, 220);
            if (e > 500) nameCard(g, a, cx, h / 2, w, (float) Math.min(1.0, (e - 500) / 500.0) * fade, t, "MOTHERSHIP DOWN!", 120, 255, 150);
        }
        unshake(g);
        if (t >= boom) flash(g, w, h, t - boom, 700);
    }

    // ---- $500M rare B: ufo crash landing
    static double[] crashPos(long tt, int w, int h) {
        double p = Math.max(0, Math.min(1, tt / 4000.0));
        double x = (w + 60) + (w / 2.0 - (w + 60)) * p + Math.sin(p * 14) * 40 * (1 - p);
        double y = -40 + (h * 0.78 + 40) * p * p;
        return new double[]{x, y};
    }

    static void ufoCrash(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, gy = (int) (h * 0.78);
        long boom = 4000;
        g.fill(0, 0, w, h, argb((int) (120 * Math.min(1.0, t / 500.0) * fade), 10, 5, 15));
        float amp = 0f;
        if (t >= 2800 && t < boom) amp = 3f + (t - 2800) / 120f;
        else if (t >= boom && t < boom + 1000) amp = 18f * (1f - (t - boom) / 1000f);
        shake(g, amp);
        g.fill(0, gy + 8, w, h, argb((int) (255 * fade), 25, 20, 30));
        if (t < boom) {
            for (int k = 18; k >= 1; k--) {
                long tk = t - k * 40L;
                if (tk < 0) continue;
                double[] p = crashPos(tk, w, h);
                double al = 1 - k / 19.0;
                int col = k % 3 == 0 ? argb((int) (150 * al * fade), 90, 90, 100) : argb((int) (220 * al * fade), 255, (int) (90 + 120 * al), 20);
                circle(g, (int) p[0], (int) p[1], (int) (14 * al) + 3, col);
            }
            double[] p = crashPos(t, w, h);
            ufoShip(g, (int) p[0], (int) p[1], t, fade);
            circle(g, (int) p[0] - 30, (int) p[1] - 8, 8, argb((int) (220 * fade), 255, 140, 30));
            circle(g, (int) p[0] + 25, (int) p[1] - 12, 6, argb((int) (220 * fade), 255, 220, 60));
            if ((t / 150) % 2 == 0) bigText(g, "!!! UFO DOWN !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 90, 60));
        } else {
            long e = t - boom;
            float decay = (float) Math.max(0.0, 1.0 - e / 2500.0);
            int fr = (int) Math.min(170, 20 + e * 0.32);
            circle(g, cx, gy, fr, argb((int) (220 * decay * fade), 255, 90, 15));
            circle(g, cx, gy, (int) (fr * 0.7), argb((int) (235 * decay * fade), 255, 170, 40));
            circle(g, cx, gy, (int) (fr * 0.4), argb((int) (255 * decay * fade), 255, 245, 190));
            int dr = (int) Math.min(w * 0.5, e * 0.35);
            if (dr > 2) ellipse(g, cx, gy + 4, dr, Math.max(2, (int) (dr * 0.18)), argb((int) (120 * Math.max(0, 1 - e / 3500.0) * fade), 120, 110, 100));
            ring(g, cx, gy, e * 0.9, 1.5, 0.3, (int) (200 * fade * Math.max(0, 1 - e * 0.9 / (w * 0.9))), 255, 220, 150);
            particles(g, cx, gy, e, 13, 80, 0.1, 0.55, 0.00028, 3200, DEBRIS, fade, 4);
            if (e > 600) nameCard(g, a, cx, h / 2, w, (float) Math.min(1.0, (e - 600) / 600.0) * fade, t, "CRASH LANDING!", 120, 255, 150);
        }
        unshake(g);
        if (t >= boom) flash(g, w, h, t - boom, 800);
    }

    // ---- $1B rare A: meteor strike
    static double[] meteorPos(long tt, int w, int h) {
        double p = Math.pow(Math.max(0, Math.min(1, tt / 2600.0)), 1.6);
        return new double[]{-40 + (w / 2.0 + 40) * p, -40 + (h * 0.8 + 40) * p};
    }

    static void meteor(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, gy = (int) (h * 0.8);
        long boom = 2600;
        g.fill(0, 0, w, h, argb((int) (140 * Math.min(1.0, t / 500.0) * fade), 30, 5, 5));
        float amp = 0f;
        if (t >= 1000 && t < boom) amp = 2f + (t - 1000) / 160f;
        else if (t >= boom && t < boom + 1500) amp = 22f * (1f - (t - boom) / 1500f);
        shake(g, amp);
        if (t < boom) {
            for (int k = 30; k >= 1; k--) {
                long tk = t - k * 35L;
                if (tk < 0) continue;
                double[] p = meteorPos(tk, w, h);
                double al = 1 - k / 31.0;
                int rr = (int) (26 * al) + 4;
                int col = k < 10 ? argb((int) (230 * al * fade), 255, (int) (120 + 100 * al), 30) : argb((int) (200 * al * fade), 110, 60, 40);
                circle(g, (int) p[0], (int) p[1], rr, col);
            }
            double[] p = meteorPos(t, w, h);
            int hr = (int) (12 + 24 * Math.min(1.0, t / 2600.0));
            circle(g, (int) p[0], (int) p[1], hr + 6, argb((int) (120 * fade), 255, 140, 30));
            circle(g, (int) p[0], (int) p[1], hr, argb((int) (255 * fade), 255, 200, 90));
            circle(g, (int) p[0], (int) p[1], hr / 2, argb((int) (255 * fade), 255, 255, 255));
            if ((t / 150) % 2 == 0) bigText(g, "!!! METEOR INCOMING !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 120, 40));
        } else {
            long e = t - boom;
            float decay = (float) Math.max(0.0, 1.0 - e / 3000.0);
            int fr = (int) Math.min(190, 25 + e * 0.38);
            circle(g, cx, gy, fr, argb((int) (220 * decay * fade), 255, 90, 15));
            circle(g, cx, gy, (int) (fr * 0.7), argb((int) (235 * decay * fade), 255, 170, 40));
            circle(g, cx, gy, (int) (fr * 0.4), argb((int) (255 * decay * fade), 255, 245, 190));
            for (int rg = 0; rg < 3; rg++) {
                double rad = Math.max(0, (e - rg * 300) * 0.9);
                ring(g, cx, gy, rad, 1.5, 0.35, (int) (200 * fade * Math.max(0, 1 - rad / (w * 0.9))), 255, 200, 120);
            }
            Random r = new Random(31);
            for (int i = 0; i < 12; i++) {
                int dir = i % 2 == 0 ? 1 : -1;
                double len = Math.min(w * 0.45, e * 0.25) * (0.5 + r.nextDouble());
                int dy = (int) ((r.nextDouble() - 0.5) * 60);
                line(g, cx, gy, (int) (cx + dir * len), gy + dy, 1, argb((int) (220 * Math.max(0, 1 - e / 4000.0) * fade), 255, 140, 30));
            }
            particles(g, cx, gy, e, 21, 100, 0.1, 0.6, 0.00022, 3500, ROCK, fade, 5);
            if (e > 700) nameCard(g, a, cx, h / 2, w, (float) Math.min(1.0, (e - 700) / 600.0) * fade, t, "METEOR IMPACT!", 255, 120, 40);
        }
        unshake(g);
        if (t >= boom) flash(g, w, h, t - boom, 900);
    }

    // ---- $1B rare B: orbital strike
    static void orbital(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long boom = 2700;
        g.fill(0, 0, w, h, argb((int) (170 * Math.min(1.0, t / 500.0) * fade), 8, 0, 0));
        float amp = 0f;
        if (t >= boom && t < boom + 1600) amp = 12f * (1f - (t - boom) / 1600f);
        shake(g, amp);
        if (t < boom) {
            double p = t / 2700.0;
            int R = (int) (130 - 90 * p);
            int al = (int) (255 * fade);
            ring(g, cx, cy, R, 1.0, 1.0, al, 255, 50, 50);
            ring(g, cx, cy, R / 2.0, 1.0, 1.0, (int) (160 * fade), 255, 50, 50);
            g.fill(cx - R - 20, cy, cx - R + 20, cy + 2, argb(al, 255, 50, 50));
            g.fill(cx + R - 20, cy, cx + R + 20, cy + 2, argb(al, 255, 50, 50));
            g.fill(cx, cy - R - 20, cx + 2, cy - R + 20, argb(al, 255, 50, 50));
            g.fill(cx, cy + R - 20, cx + 2, cy + R + 20, argb(al, 255, 50, 50));
            int digit = Math.max(1, 3 - (int) (t / 900));
            bigText(g, String.valueOf(digit), cx, cy - 16, 4.0f, argb(al, 255, 255, 255));
            if ((t / 200) % 2 == 0) bigText(g, "TARGET LOCKED", cx, 20, 2.2f, argb(al, 255, 70, 70));
        } else {
            long e = t - boom;
            int bot = e < 250 ? (int) (cy * e / 250.0) : cy + 20;
            double bf = e < 1600 ? 1.0 : Math.max(0, 1 - (e - 1600) / 700.0);
            int bw = (int) (30 + 14 * Math.sin(e / 40.0));
            g.fill(cx - (int) (bw * 1.6), 0, cx + (int) (bw * 1.6), bot, argb((int) (90 * bf * fade), 255, 60, 30));
            g.fill(cx - bw, 0, cx + bw, bot, argb((int) (170 * bf * fade), 255, 160, 60));
            g.fill(cx - bw / 3, 0, cx + bw / 3, bot, argb((int) (255 * bf * fade), 255, 255, 255));
            if (e >= 250) {
                long ee = e - 250;
                float decay = (float) Math.max(0.0, 1.0 - ee / 3000.0);
                int fr = (int) Math.min(160, 20 + ee * 0.33);
                circle(g, cx, cy, fr, argb((int) (210 * decay * fade), 255, 90, 15));
                circle(g, cx, cy, (int) (fr * 0.65), argb((int) (230 * decay * fade), 255, 190, 70));
                circle(g, cx, cy, (int) (fr * 0.35), argb((int) (255 * decay * fade), 255, 250, 210));
                for (int rg = 0; rg < 3; rg++) {
                    double rad = Math.max(0, (ee - rg * 300) * 0.85);
                    ring(g, cx, cy, rad, 1.4, 0.8, (int) (200 * fade * Math.max(0, 1 - rad / (w * 0.9))), 255, 180, 120);
                }
                particles(g, cx, cy, ee, 41, 90, 0.08, 0.55, 0.00018, 3200, FIRE, fade, 4);
            }
            if (e > 900) nameCard(g, a, cx, cy, w, (float) Math.min(1.0, (e - 900) / 600.0) * fade, t, "ORBITAL STRIKE!", 255, 80, 80);
        }
        unshake(g);
        if (t >= boom + 250) flash(g, w, h, t - boom - 250, 900);
    }


    // ================= SCENE LIBRARY (26.3 update) =================

    static final long NEVER = Long.MAX_VALUE / 4;
    static final int[][] GOLD = {{255, 200, 40}, {255, 245, 150}, {255, 170, 20}};
    static final int[][] CDCOL = {{100, 255, 120}, {200, 255, 80}, {255, 220, 60}, {255, 140, 40}, {255, 60, 60}};

    static void textL(GuiGraphicsExtractor g, String text, float x, float y, float scale, int color) {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        g.text(Minecraft.getInstance().font, Component.literal(text), 0, 0, color, true);
        g.pose().popMatrix();
    }

    static void stars(GuiGraphicsExtractor g, int w, int h, long t, float fade, int n) {
        Random rs = new Random(42);
        for (int i = 0; i < n; i++) {
            int x = rs.nextInt(w), y = rs.nextInt(Math.max(1, h));
            double tw = 0.5 + 0.5 * Math.sin(t / 250.0 + i);
            g.fill(x, y, x + 1, y + 1, argb((int) (255 * tw * fade), 255, 255, 255));
        }
    }

    static void space(GuiGraphicsExtractor g, int w, int h, long t, float fade, int alpha) {
        g.fill(0, 0, w, h, argb((int) (alpha * Math.min(1.0, t / 500.0) * fade), 3, 0, 15));
        stars(g, w, h, t, fade, 160);
    }

    static void warp(GuiGraphicsExtractor g, int cx, int cy, long t, double speed, int n, float fade) {
        Random r = new Random(5);
        double maxD = Math.max(cx, cy) * 1.5;
        for (int i = 0; i < n; i++) {
            double ang = r.nextDouble() * Math.PI * 2;
            double ph = (r.nextDouble() + t * 0.0006 * speed) % 1.0;
            double d0 = ph * ph * maxD, len = 3 + ph * 55 * speed;
            int x0 = (int) (cx + Math.cos(ang) * d0), y0 = (int) (cy + Math.sin(ang) * d0);
            int x1 = (int) (cx + Math.cos(ang) * (d0 + len)), y1 = (int) (cy + Math.sin(ang) * (d0 + len));
            line(g, x0, y0, x1, y1, 0, argb((int) (255 * Math.min(1.0, ph * 2) * fade), 180, 220, 255));
        }
    }

    static void galaxy(GuiGraphicsExtractor g, int cx, int cy, long t, double R, double spin, double tilt, int arms, float fade, int hue) {
        for (int arm = 0; arm < arms; arm++) {
            for (int i = 0; i < 120; i++) {
                double f = i / 120.0, r = f * R;
                double ang = arm * Math.PI * 2 / arms + r * 0.04 + spin;
                int x = (int) (cx + Math.cos(ang) * r * 1.5), y = (int) (cy + Math.sin(ang) * r * tilt);
                int rr, gg, bb;
                if (hue == 0) { rr = (int) (120 + 135 * f); gg = (int) (60 + 60 * (1 - f)); bb = (int) (255 - 100 * f); }
                else if (hue == 1) { rr = (int) (60 + 60 * f); gg = (int) (150 + 100 * f); bb = 255; }
                else { rr = 255; gg = (int) (120 + 110 * f); bb = (int) (40 + 60 * f); }
                int s = 1 + (i % 7 == 0 ? 2 : (i % 3 == 0 ? 1 : 0));
                g.fill(x, y, x + s, y + s, argb((int) (230 * fade * (1 - f * 0.5)), rr, gg, bb));
            }
        }
    }

    static void blast(GuiGraphicsExtractor g, int x, int y, long e, double sc, float fade) {
        if (e < 0 || e > 2600) return;
        float dec = (float) Math.max(0.0, 1.0 - e / 2200.0);
        int fr = (int) ((25 + Math.min(e, 600) * 0.35) * sc);
        circle(g, x, y, fr, argb((int) (210 * dec * fade), 255, 90, 15));
        circle(g, x, y, (int) (fr * 0.7), argb((int) (230 * dec * fade), 255, 170, 40));
        circle(g, x, y, (int) (fr * 0.4), argb((int) (255 * dec * fade), 255, 245, 190));
        ring(g, x, y, e * 0.45 * sc, 1.2, 0.8, (int) (160 * dec * fade), 255, 200, 120);
        particles(g, x, y, e, x * 31L + y, 22, 0.04 * sc, 0.3 * sc, 0.0002, 2200, FIRE, fade, 3);
    }

    static void mushroom(GuiGraphicsExtractor g, int cx, int gy, long e, double sc, float fade) {
        if (e < 0) return;
        double p = Math.min(1.0, e / 2600.0);
        float al = (float) Math.max(0.0, 1.0 - e / 6500.0) * fade;
        int stemH = (int) (130 * p * sc), capR = (int) ((75 * p + 5) * sc);
        int capY = gy - stemH - (int) (capR * 0.5);
        circle(g, cx, gy, (int) ((60 * p + 8) * sc), argb((int) (230 * al), 255, 120, 20));
        for (int i = 0; i < stemH; i++) {
            int half = (int) ((12 + 10 * (1 - i / Math.max(1.0, (double) stemH))) * sc);
            g.fill(cx - half, gy - i - 1, cx + half, gy - i, argb((int) (230 * al), 210, Math.min(255, 90 + i / 2), 20));
        }
        circle(g, cx, capY, capR, argb((int) (235 * al), 230, 90, 15));
        circle(g, cx - capR / 4, capY - capR / 5, (int) (capR * 0.7), argb((int) (235 * al), 255, 160, 40));
        circle(g, cx - capR / 3, capY - capR / 3, (int) (capR * 0.35), argb((int) (240 * al), 255, 235, 150));
    }

    static void city(GuiGraphicsExtractor g, int w, int h, int gy, long t, long e0, long seed, float fade) {
        g.fill(0, gy, w, h, argb((int) (255 * fade), 18, 16, 24));
        Random r = new Random(seed);
        int x = 0, i = 0;
        while (x < w) {
            int bw = 14 + r.nextInt(22), bh = 30 + r.nextInt(Math.max(1, (int) (h * 0.35)));
            long delay = r.nextInt(1800);
            int sh = 40 + r.nextInt(40);
            long e = t - e0 - delay;
            double c = e <= 0 ? 0 : Math.min(1.0, e / 900.0);
            int curH = (int) (bh * (1 - c * 0.92)), top = gy - curH;
            int col = c > 0 ? argb((int) (255 * fade), sh / 2 + (int) (50 * (1 - c)), sh / 3, sh / 3)
                            : argb((int) (255 * fade), sh, sh, sh + 20);
            g.fill(x, top, x + bw, gy, col);
            if (c <= 0) {
                for (int wy = top + 4; wy < gy - 4; wy += 8)
                    for (int wx = x + 3; wx < x + bw - 3; wx += 6)
                        if ((wx * 7 + wy * 13 + i * 5 + (int) (t / 400)) % 5 != 0)
                            g.fill(wx, wy, wx + 3, wy + 4, argb((int) (230 * fade), 255, 220, 120));
            } else {
                blast(g, x + bw / 2, top + curH / 3, e, 0.45, fade);
                circle(g, x + bw / 2, top, (int) (4 + 3 * Math.abs(Math.sin(t / 60.0 + i))), argb((int) (230 * fade), 255, 140, 30));
            }
            x += bw + 2; i++;
        }
    }

    static void bsod(GuiGraphicsExtractor g, Alert a, int w, int h, long t, float fade, int pct) {
        g.fill(0, 0, w, h, argb((int) (255 * fade), 0, 90, 170));
        float s = Math.min(2f, w * 0.9f / 300f);
        int white = argb((int) (255 * fade), 255, 255, 255);
        float x = w * 0.08f, y0 = h * 0.1f;
        textL(g, ":(", x, y0, s * 4f, white);
        textL(g, "Your PC ran into a problem and needs to restart.", x, y0 + 40 * s, s, white);
        textL(g, "We're collecting error info about " + a.name + "'s", x, y0 + 54 * s, s, white);
        textL(g, "bounty donation, then we'll restart for you.", x, y0 + 66 * s, s, white);
        textL(g, pct + "% complete", x, y0 + 86 * s, s * 1.4f, white);
        textL(g, "Stop code: DONATION_TOO_POWERFUL", x, y0 + 112 * s, s, white);
        textL(g, "What failed: " + a.name + ".sys", x, y0 + 124 * s, s, white);
        for (int i = 0; i < 6; i++)
            for (int j = 0; j < 6; j++)
                if (((i * 7 + j * 3) % 3) != 0) {
                    int qx = (int) x + i * 4, qy = (int) (y0 + 140 * s) + j * 4;
                    g.fill(qx, qy, qx + 4, qy + 4, white);
                }
    }

    static void glitch(GuiGraphicsExtractor g, int w, int h, long t, double k, float fade) {
        Random r = new Random(t / 60);
        int n = (int) (10 * k);
        for (int i = 0; i < n; i++) {
            int y = r.nextInt(h), bh = 2 + r.nextInt(16), c = r.nextInt(3);
            int al = (int) (Math.min(150, 60 + 40 * k) * fade);
            g.fill(0, y, w, y + bh, argb(al, c == 0 ? 255 : 0, c == 1 ? 255 : 0, c == 2 ? 255 : 0));
            int bx = r.nextInt(w);
            g.fill(bx, y, Math.min(w, bx + 20 + r.nextInt(120)), y + bh, argb(al, 255, 255, 255));
        }
    }

    static void matrix(GuiGraphicsExtractor g, int w, int h, long t, double k, float fade) {
        for (int col = 0; col < w / 6; col++) {
            Random r = new Random(col * 977L);
            double spd = 0.08 + r.nextDouble() * 0.18;
            int len = 8 + r.nextInt(20);
            double off = r.nextDouble() * h * 2;
            double head = (t * spd + off) % (h + len * 8);
            for (int j = 0; j < len; j++) {
                int y = (int) (head - j * 8);
                if (y < 0 || y > h) continue;
                int al = (int) (255 * (1 - j / (double) len) * k * fade);
                g.fill(col * 6, y, col * 6 + 4, y + 6, argb(al, j == 0 ? 200 : 0, 255, j == 0 ? 200 : 60));
            }
        }
    }

    static void planet(GuiGraphicsExtractor g, int x, int y, int r, float fade, int cr, int cg, int cb) {
        circle(g, x, y, r, argb((int) (255 * fade), cr, cg, cb));
        circle(g, x + r / 4, y + r / 4, (int) (r * 0.55), argb((int) (80 * fade), 0, 0, 0));
        circle(g, x - r / 3, y - r / 3, (int) (r * 0.3), argb((int) (110 * fade), 255, 255, 255));
    }

    static void cracks(GuiGraphicsExtractor g, int x, int y, int r, double p, float fade) {
        Random rr = new Random(17);
        for (int i = 0; i < 9; i++) {
            double ang = rr.nextDouble() * Math.PI * 2;
            line(g, x, y, (int) (x + Math.cos(ang) * r * p), (int) (y + Math.sin(ang) * r * p), 1, argb((int) (255 * fade), 255, 200, 80));
        }
    }

    static void missile(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, double p, float fade) {
        double q0 = Math.max(0, p - 0.18);
        int x = (int) (x0 + (x1 - x0) * p), y = (int) (y0 + (y1 - y0) * p);
        int tx = (int) (x0 + (x1 - x0) * q0), ty = (int) (y0 + (y1 - y0) * q0);
        line(g, tx, ty, x, y, 1, argb((int) (150 * fade), 255, 140, 40));
        line(g, tx, ty, x, y, 0, argb((int) (255 * fade), 255, 240, 200));
        circle(g, x, y, 3, argb((int) (255 * fade), 255, 255, 255));
    }

    static void bills(GuiGraphicsExtractor g, int w, int h, long t, int n, float fade) {
        Random r = new Random(77);
        for (int i = 0; i < n; i++) {
            int x = r.nextInt(w);
            long delay = r.nextInt(2500);
            double spd = 0.08 + r.nextDouble() * 0.12;
            if (t < delay) continue;
            int y = (int) (-10 + ((t - delay) * spd) % (h + 20));
            int sway = (int) (Math.sin((t + i * 91) / 200.0) * 8);
            g.fill(x + sway, y, x + sway + 10, y + 5, argb((int) (255 * fade), 60, 190, 95));
            g.fill(x + sway + 3, y + 1, x + sway + 7, y + 4, argb((int) (255 * fade), 30, 120, 60));
        }
    }

    static void eruption(GuiGraphicsExtractor g, int x, int y, long e, long seed, int n, float fade) {
        if (e < 0) return;
        Random r = new Random(seed);
        for (int i = 0; i < n; i++) {
            double ang = -Math.PI * (0.15 + 0.7 * r.nextDouble());
            double spd = 0.15 + r.nextDouble() * 0.35;
            int gc = 120 + r.nextInt(100);
            double al = 1 - e / 2200.0;
            if (al <= 0) continue;
            int px = (int) (x + Math.cos(ang) * spd * e), py = (int) (y + Math.sin(ang) * spd * e + 0.0004 * e * e);
            g.fill(px, py, px + 3, py + 3, argb((int) (255 * al * fade), 255, gc, 20));
        }
    }

    static void ufoShipS(GuiGraphicsExtractor g, int x, int y, long t, float fade, float s) {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(s, s);
        ufoShip(g, 0, 0, t, fade);
        g.pose().popMatrix();
    }

    static void diskHole(GuiGraphicsExtractor g, int cx, int cy, long t, double R, int hr, float fade) {
        for (int i = 0; i < 240; i++) {
            double f = 1 - ((t * 0.0003 + i * 0.0137) % 1.0);
            double r = R * f;
            double ang = i * 2.399 + t * 0.002 * (1.5 + 2 * (1 - f));
            int x = (int) (cx + Math.cos(ang) * r * 1.8), y = (int) (cy + Math.sin(ang) * r * 0.45);
            int[] c = f < 0.3 ? new int[]{255, 240, 200} : f < 0.6 ? new int[]{255, 150, 50} : new int[]{150, 110, 255};
            int s = f < 0.3 ? 3 : 2;
            g.fill(x, y, x + s, y + s, argb((int) (240 * fade), c[0], c[1], c[2]));
        }
        circle(g, cx, cy, hr + 6, argb((int) (120 * fade), 255, 200, 120));
        circle(g, cx, cy, hr, argb((int) (255 * fade), 0, 0, 0));
    }

    static void countdownDigit(GuiGraphicsExtractor g, int cx, int cy, long t, long start, long step, int from, float fade) {
        long e = t - start;
        if (e < 0) return;
        int idx = (int) (e / step);
        if (idx >= from) return;
        double ph = (e % step) / (double) step;
        int[] c = CDCOL[Math.min(idx, CDCOL.length - 1)];
        float s = 6f + 6f * (float) Math.pow(1 - ph, 3);
        int al = (int) (255 * fade * Math.min(1.0, ph * 6 + 0.35));
        ring(g, cx, cy, 30 + ph * 320, 1.0, 1.0, (int) (190 * (1 - ph) * fade), c[0], c[1], c[2]);
        String d = String.valueOf(from - idx);
        bigText(g, d, cx + 4, cy - s * 4 + 4, s, argb((int) (150 * fade), 0, 0, 0));
        bigText(g, d, cx, cy - s * 4, s, argb(al, c[0], c[1], c[2]));
    }

    /** Universal huge finale: mega explosion, shockwaves, fireworks, then the donor name + amount. */
    static void finale(GuiGraphicsExtractor g, Alert a, long t, long e, int w, int h, float fade, String top, int r, int gr, int b) {
        if (e < 0) return;
        int cx = w / 2, cy = h / 2;
        shake(g, e < 1400 ? 22f * (1f - e / 1400f) : 0f);
        g.fill(0, 0, w, h, argb((int) (Math.min(140, e * 0.25) * fade), 0, 0, 0));
        float decay = (float) Math.max(0.0, 1.0 - e / 4500.0);
        int fr = (int) Math.min(Math.max(w, h) * 0.6, 30 + e * 0.55);
        circle(g, cx, cy, fr, argb((int) (150 * decay * fade), 255, 90, 15));
        circle(g, cx, cy, (int) (fr * 0.7), argb((int) (200 * decay * fade), 255, 170, 40));
        circle(g, cx, cy, (int) (fr * 0.4), argb((int) (255 * decay * fade), 255, 245, 200));
        for (int rg = 0; rg < 4; rg++) {
            double rad = Math.max(0, (e - rg * 250) * 0.9);
            int[] c = RAINBOW[rg];
            ring(g, cx, cy, rad, 1.4, 0.85, (int) (200 * fade * Math.max(0, 1 - rad / (w * 1.0))), c[0], c[1], c[2]);
        }
        particles(g, cx, cy, e, 71, 150, 0.08, 0.7, 0.00018, 4000, RAINBOW, fade, 5);
        particles(g, cx, cy, e, 72, 80, 0.05, 0.5, 0.00022, 3500, FIRE, fade, 5);
        for (int i = 0; i < 8; i++) {
            long fe = e - 1200 - i * 450L;
            if (fe <= 0) continue;
            Random rr = new Random(300 + i);
            particles(g, (int) (w * (0.1 + 0.8 * rr.nextDouble())), (int) (h * (0.15 + 0.5 * rr.nextDouble())), fe, 400 + i, 45, 0.04, 0.2, 0.00012, 1700, RAINBOW, fade, 3);
        }
        if (e > 500) nameCard(g, a, cx, cy, w, (float) Math.min(1.0, (e - 500) / 600.0) * fade, t, top, r, gr, b);
        unshake(g);
        flash(g, w, h, e, 1100);
    }

    // ================= NEW RARE ANIMATIONS (tiers 1-5, variants 3 & 4) =================

    // ---- $1M v3: piggy bank bursts
    static void piggy(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2 + 15;
        long boom = 2200;
        if (t < boom) {
            int ox = (int) ((Math.random() - 0.5) * (2 + t / 110.0)), oy = (int) ((Math.random() - 0.5) * (2 + t / 110.0));
            int r = 26 + (int) (t / 85.0), px = cx + ox, py = cy + oy;
            int al = (int) (255 * fade);
            circle(g, px - r * 6 / 10, py - r * 9 / 10, r / 3, argb(al, 255, 130, 160));
            circle(g, px + r * 6 / 10, py - r * 9 / 10, r / 3, argb(al, 255, 130, 160));
            circle(g, px, py, r, argb(al, 255, 160, 190));
            ellipse(g, px, py + r / 5, Math.max(2, r / 3), Math.max(2, r / 4), argb(al, 255, 110, 150));
            g.fill(px - r / 6 - 1, py + r / 5 - 1, px - r / 6 + 2, py + r / 5 + 3, argb(al, 120, 30, 60));
            g.fill(px + r / 6 - 1, py + r / 5 - 1, px + r / 6 + 2, py + r / 5 + 3, argb(al, 120, 30, 60));
            g.fill(px - r / 3 - 2, py - r / 3, px - r / 3 + 2, py - r / 3 + 4, argb(al, 20, 20, 20));
            g.fill(px + r / 3 - 2, py - r / 3, px + r / 3 + 2, py - r / 3 + 4, argb(al, 20, 20, 20));
            g.fill(px - 8, py - r - 1, px + 8, py - r + 3, argb(al, 90, 40, 60));
        } else {
            long e = t - boom;
            circle(g, cx, cy, (int) Math.min(70, 20 + e * 0.3), argb((int) (220 * Math.max(0, 1 - e / 450.0) * fade), 255, 230, 150));
            particles(g, cx, cy, e, 3, 70, 0.1, 0.5, 0.0004, 2200, GOLD, fade, 4);
            flash(g, w, h, e, 300);
        }
        small(g, a, t, w, fade);
    }

    // ---- $1M v4: slot machine jackpot
    static void slot(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2 + 10;
        int al = (int) (255 * fade);
        g.fill(cx - 72, cy - 32, cx + 72, cy + 34, argb(al, 255, 200, 40));
        g.fill(cx - 68, cy - 28, cx + 68, cy + 30, argb(al, 40, 10, 10));
        String[] sy = {"7", "$", "#", "*"};
        for (int k = 0; k < 3; k++) {
            int x0 = cx - 60 + k * 42;
            long lock = 1500 + k * 600L;
            String s = t >= lock ? "7" : sy[(int) ((t / 70 + k) % 4)];
            g.fill(x0, cy - 24, x0 + 38, cy + 24, argb(al, 245, 245, 245));
            bigText(g, s, x0 + 19, cy - 12, 3f, t >= lock ? argb(al, 220, 30, 30) : argb(al, 60, 60, 60));
        }
        for (int i = 0; i < 12; i++) {
            boolean on = ((t / 120) + i) % 2 == 0;
            int lx = cx - 72 + i * 12;
            g.fill(lx, cy - 32, lx + 4, cy - 29, on ? argb(al, 255, 255, 255) : argb(al, 255, 120, 0));
        }
        if (t >= 3300) {
            long e = t - 3300;
            bigText(g, "JACKPOT!", cx, cy + 40, 2.2f, argb(al, 255, 215, 60));
            particles(g, cx, cy, e, 9, 70, 0.1, 0.45, 0.0004, 1600, GOLD, fade, 4);
            flash(g, w, h, e, 250);
        }
        small(g, a, t, w, fade);
    }

    // ---- $10M v3: money rain
    static void moneyRain(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        g.fill(0, 0, w, h, argb((int) (90 * Math.min(1.0, t / 400.0) * fade), 0, 40, 10));
        bills(g, w, h, t, 90, fade);
        float pulse = 1f + 0.08f * (float) Math.sin(t / 100.0);
        bigText(g, "$", w / 2f, h / 2f - 20, 8f * pulse, argb((int) (60 * fade), 255, 230, 100));
        medium(g, a, t, w, fade);
    }

    // ---- $10M v4: rocket launch
    static void rocket(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2;
        long boom = 2200;
        g.fill(0, 0, w, h, argb((int) (110 * Math.min(1.0, t / 400.0) * fade), 0, 5, 25));
        if (t < boom) {
            double p = t / (double) boom;
            int y = (int) (h + 30 - (h * 0.8 + 30) * p * p);
            for (int k = 1; k <= 14; k++) {
                double pk = Math.max(0, (t - k * 40L) / (double) boom);
                int yk = (int) (h + 30 - (h * 0.8 + 30) * pk * pk);
                circle(g, cx + (k % 2 == 0 ? 2 : -2), yk + 16, 3 + k / 2, argb((int) (200 * (1 - k / 15.0) * fade), 220, 220, 230));
            }
            int al = (int) (255 * fade);
            g.fill(cx - 6, y - 20, cx + 6, y + 14, argb(al, 235, 235, 245));
            ellipse(g, cx, y - 20, 6, 10, argb(al, 230, 50, 50));
            g.fill(cx - 12, y + 4, cx - 6, y + 16, argb(al, 230, 50, 50));
            g.fill(cx + 6, y + 4, cx + 12, y + 16, argb(al, 230, 50, 50));
            circle(g, cx, y + 20, 6 + (int) (3 * Math.abs(Math.sin(t / 40.0))), argb(al, 255, 170, 40));
        } else {
            long e = t - boom;
            particles(g, cx, (int) (h * 0.2), e, 5, 90, 0.04, 0.3, 0.00012, 2600, RAINBOW, fade, 3);
            flash(g, w, h, e, 300);
        }
        medium(g, a, t, w, fade);
    }

    // ---- $100M v3: hyperspace jump
    static void hyperspace(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long jump = 3000;
        g.fill(0, 0, w, h, argb((int) (230 * Math.min(1.0, t / 300.0) * fade), 2, 0, 12));
        if (t < jump) {
            warp(g, cx, cy, t, 0.6 + t / 900.0, 170, fade);
            if ((t / 200) % 2 == 0) bigText(g, "HYPERSPACE JUMP", cx, 20, 2.0f, argb((int) (255 * fade), 150, 220, 255));
            return;
        }
        long e = t - jump;
        stars(g, w, h, t, fade, 140);
        int px = (int) (w * 0.8), py = (int) (h * 0.72);
        planet(g, px, py, 40, fade, 90, 120, 255);
        ring(g, px, py, 70, 1.0, 0.25, (int) (200 * fade), 255, 220, 160);
        warp(g, cx, cy, t, Math.max(0.0, 3.0 - e / 400.0), 120, fade);
        if (e > 400) nameCard(g, a, cx, cy, w, (float) Math.min(1.0, (e - 400) / 600.0) * fade, t, "ARRIVED!", 150, 220, 255);
        flash(g, w, h, e, 900);
    }

    // ---- $100M v4: comet storm
    static void comets(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        space(g, w, h, t, fade, 235);
        Random r = new Random(55);
        for (int i = 0; i < 28; i++) {
            long delay = r.nextInt(2500);
            double spd = 0.00025 + r.nextDouble() * 0.0004;
            int x0 = r.nextInt(w + 200);
            if (t < delay) continue;
            double p = ((t - delay) * spd) % 1.0;
            int hx = (int) (x0 - p * (w * 0.8)), hy = (int) (-20 + p * (h + 40));
            for (int k = 1; k <= 10; k++) {
                double pk = Math.max(0, p - k * 0.012);
                int tx = (int) (x0 - pk * (w * 0.8)), ty = (int) (-20 + pk * (h + 40));
                circle(g, tx, ty, Math.max(1, 4 - k / 3), argb((int) (200 * (1 - k / 11.0) * fade), 150, 210, 255));
            }
            circle(g, hx, hy, 4, argb((int) (255 * fade), 255, 255, 255));
        }
        float pulse = 1f + 0.1f * (float) Math.sin(t / 120.0);
        circle(g, cx, cy, (int) (30 * pulse), argb((int) (50 * fade), 255, 240, 180));
        circle(g, cx, cy, (int) (12 * pulse), argb((int) (255 * fade), 255, 255, 230));
        if (t > 800) nameCard(g, a, cx, cy, w, (float) Math.min(1.0, (t - 800) / 700.0) * fade, t, "COMET STORM!", 150, 210, 255);
    }

    // ---- $500M v3: UFO fleet
    static void fleet(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2;
        space(g, w, h, t, fade, 235);
        float s = Math.min(0.75f, w / 560f);
        long[] boomT = {5000, 5600, 6200};
        for (int i = 0; i < 3; i++) {
            int bx = (int) (w * (0.2 + 0.3 * i)), by = (int) (h * 0.3 + (i % 2) * 24);
            double ease = Math.min(1.0, Math.max(0, (t - i * 300L) / 1800.0));
            ease = 1 - Math.pow(1 - ease, 3);
            int y = (int) (-60 + (by + 60) * ease);
            long e = t - boomT[i];
            if (e < 0) {
                if (t > 2000) {
                    for (int k = 0; k < (h - y); k += 3) {
                        int half = (int) (8 * s + k / 7);
                        g.fill(bx - half, y + 10 + k, bx + half, y + 13 + k, argb((int) (40 * fade), 120, 255, 150));
                    }
                }
                int ox = t > 3800 ? (int) ((Math.random() - 0.5) * 8) : 0;
                ufoShipS(g, bx + ox, y, t, fade, s);
            } else {
                blast(g, bx, by, e, 1.8, fade);
            }
        }
        if (t <= 3800) bigText(g, "INVASION FLEET INCOMING", cx, 6, 2.0f, argb((int) (255 * fade), 120, 255, 150));
        else if (t < 5000 && (t / 100) % 2 == 0) bigText(g, "!!! FLEET OVERLOAD !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 70, 70));
        if (t >= 6200) {
            long e = t - 6200;
            flash(g, w, h, e, 800);
            if (e > 400) nameCard(g, a, cx, h / 2, w, (float) Math.min(1.0, (e - 400) / 600.0) * fade, t, "FLEET DESTROYED!", 120, 255, 150);
        }
    }

    // ---- $500M v4: giant mothership superbeam
    static void mothership(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2;
        space(g, w, h, t, fade, 235);
        float s = Math.min(2.4f, w / 200f);
        int uy0 = (int) (h * 0.26);
        long fire = 4800, boom = 6500;
        double ease = Math.min(1.0, t / 2000.0);
        ease = 1 - Math.pow(1 - ease, 3);
        int uy = (int) (-80 + (uy0 + 80) * ease);
        int ny = uy + (int) (20 * s);
        shake(g, (t > 2000 && t < boom) ? 2f + (t - 2000) / 450f : 0f);
        if (t < boom) {
            ufoShipS(g, cx, uy, t, fade, s);
            if (t > 2000) {
                double ch = Math.min(1.0, (t - 2000) / 2800.0);
                int br = (int) (8 + 30 * ch);
                circle(g, cx, ny, br + 8, argb((int) (70 * fade), 120, 255, 150));
                circle(g, cx, ny, br, argb((int) (220 * fade), 200, 255, 220));
                ring(g, cx, ny, (t % 700) / 700.0 * 120, 1, 1, (int) (150 * fade), 120, 255, 150);
            }
            if (t >= fire) {
                long e = t - fire;
                int bw = (int) Math.min(w * 0.6, 12 + e * 0.5);
                g.fill(cx - bw, ny, cx + bw, h, argb((int) (90 * fade), 120, 255, 150));
                g.fill(cx - bw / 2, ny, cx + bw / 2, h, argb((int) (180 * fade), 200, 255, 220));
                g.fill(cx - bw / 5, ny, cx + bw / 5, h, argb((int) (255 * fade), 255, 255, 255));
                g.fill(0, 0, w, h, argb((int) (Math.min(255, e * 0.14) * fade), 255, 255, 255));
            }
        } else {
            long e = t - boom;
            blast(g, cx, uy0, e, 2.2, fade);
            finale(g, a, t, e, w, h, fade, "MOTHERSHIP OVERLOAD!", 120, 255, 150);
        }
        unshake(g);
    }

    // ---- $1B v3: triple nuke
    static void tripleNuke(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, gy = (int) (h * 0.8);
        g.fill(0, 0, w, gy, argb((int) (255 * Math.min(1.0, t / 300.0) * fade), 12, 6, 22));
        circle(g, (int) (w * 0.85), (int) (h * 0.15), 18, argb((int) (230 * fade), 235, 235, 245));
        long[] bt = {1500, 3200, 4900};
        int[] bx = {(int) (w * 0.25), (int) (w * 0.75), cx};
        float amp = 0f;
        for (int i = 0; i < 3; i++) {
            long e = t - bt[i];
            if (e >= 0 && e < 1200) amp = Math.max(amp, 18f * (1f - e / 1200f));
        }
        shake(g, amp);
        city(g, w, h, gy, t, bt[2], 5, fade);
        for (int i = 0; i < 3; i++) mushroom(g, bx[i], gy, t - bt[i], 0.8 + 0.15 * i, fade);
        if (t < 1500 && (t / 150) % 2 == 0) bigText(g, "!!! NUKES INCOMING !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 70, 70));
        unshake(g);
        for (int i = 0; i < 3; i++) flash(g, w, h, t - bt[i], 500 + i * 200);
        finale(g, a, t, t - (bt[2] + 800), w, h, fade, "TRIPLE NUKE!", 255, 120, 40);
    }

    // ---- $1B v4: planet destroyer superlaser
    static void planetKiller(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        space(g, w, h, t, fade, 240);
        int sx = (int) (w * 0.12), sy = (int) (h * 0.2);
        long fire = 4000, hit = 4300, boom = 6200;
        shake(g, (t >= hit && t < boom) ? 4f + (t - hit) / 150f : 0f);
        circle(g, sx, sy, 26, argb((int) (255 * fade), 120, 125, 140));
        g.fill(sx - 26, sy - 1, sx + 26, sy + 1, argb((int) (255 * fade), 60, 65, 80));
        circle(g, sx + 9, sy - 8, 7, argb((int) (255 * fade), 80, 85, 100));
        if (t > 1000) {
            double ch = Math.min(1.0, (t - 1000) / 3000.0);
            circle(g, sx + 9, sy - 8, (int) (3 + 10 * ch), argb((int) (200 * fade), 120, 255, 150));
        }
        if (t < boom) {
            planet(g, cx, cy, 60, fade, 60, 140, 220);
            if (t >= fire) {
                line(g, sx + 9, sy - 8, cx, cy, 4, argb((int) (70 * fade), 120, 255, 150));
                line(g, sx + 9, sy - 8, cx, cy, 2, argb((int) (255 * fade), 230, 255, 230));
            }
            if (t >= hit) {
                cracks(g, cx, cy, 60, Math.min(1.0, (t - hit) / 1900.0), fade);
                circle(g, cx, cy, 14, argb((int) (180 * fade), 255, 150, 40));
            }
            if (t < fire && (t / 250) % 2 == 0) bigText(g, "SUPERLASER CHARGING", cx, 6, 2.0f, argb((int) (255 * fade), 120, 255, 150));
        } else {
            long e = t - boom;
            blast(g, cx, cy, e, 3.0, fade);
            particles(g, cx, cy, e, 13, 90, 0.1, 0.6, 0.00022, 3500, ROCK, fade, 6);
            finale(g, a, t, e, w, h, fade, "PLANET DESTROYED!", 120, 255, 150);
        }
        unshake(g);
    }

    // ================= THE BILLIONS: 2B / 3B / 4B / 5B =================

    // ---- 2B scenes (mode 0 meteors, 1 missiles, 2 ufo bombers, 3 earthquake, 4 mega bomb)
    static void cityScene(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade, int mode) {
        int cx = w / 2, gy = (int) (h * 0.78);
        long boom = mode == 4 ? 6500 : 7500;
        long e0 = mode == 3 ? 2000 : mode == 4 ? 5200 : 3200;
        g.fill(0, 0, w, h, argb((int) (255 * Math.min(1.0, t / 300.0) * fade), 12, 8, 28));
        stars(g, w, gy, t, fade, 100);
        circle(g, (int) (w * 0.82), (int) (h * 0.14), 16, argb((int) (230 * fade), 235, 235, 245));
        shake(g, (t >= e0 && t < boom) ? 4f + (t - e0) / 400f : 0f);
        city(g, w, h, gy, t, e0, 5, fade);
        switch (mode) {
            case 0 -> {
                for (int i = 0; i < 14; i++) {
                    long hit = 1200 + i * 170L, fl = 900;
                    int tx = (int) (w * (0.05 + 0.9 * new Random(200 + i).nextDouble()));
                    if (t >= hit - fl && t < hit) missile(g, tx - (int) (w * 0.3), -20, tx, gy - 40, (t - (hit - fl)) / (double) fl, fade);
                    else if (t >= hit) blast(g, tx, gy - 40, t - hit, 0.8, fade);
                }
                if (t < 1200 && (t / 150) % 2 == 0) bigText(g, "!!! METEOR SWARM !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 120, 40));
            }
            case 1 -> {
                for (int i = 0; i < 20; i++) {
                    long hit = 1800 + i * 200L, fl = 1100;
                    int tx = (int) (w * (0.05 + 0.9 * new Random(400 + i).nextDouble()));
                    if (t >= hit - fl && t < hit) missile(g, i % 2 == 0 ? -30 : w + 30, -30, tx, gy - 40, (t - (hit - fl)) / (double) fl, fade);
                    else if (t >= hit) blast(g, tx, gy - 40, t - hit, 0.8, fade);
                }
                if (t < 2500 && (t / 150) % 2 == 0) bigText(g, "!!! MISSILES INCOMING !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 70, 70));
            }
            case 2 -> {
                for (int i = 0; i < 3; i++) {
                    int ux = (int) (w * (0.2 + 0.3 * i)), uy0 = (int) (h * 0.18 + (i % 2) * 20);
                    double ease = Math.min(1.0, Math.max(0, (t - i * 300L) / 1500.0));
                    ease = 1 - Math.pow(1 - ease, 3);
                    int uy = (int) (-60 + (uy0 + 60) * ease);
                    long eb = t - (6800 + i * 300L);
                    if (eb < 0) ufoShipS(g, ux, uy, t, fade, 0.6f);
                    else blast(g, ux, uy0, eb, 1.6, fade);
                }
                for (int k = 0; k < 16; k++) {
                    long hit = 1800 + k * 260L;
                    int ux = (int) (w * (0.2 + 0.3 * (k % 3))), uy0 = (int) (h * 0.18 + ((k % 3) % 2) * 20);
                    int tx = ux + new Random(500 + k).nextInt(80) - 40;
                    if (t >= hit - 250 && t < hit) line(g, ux, uy0 + 12, tx, gy - 40, 1, argb((int) (255 * fade), 255, 70, 70));
                    else if (t >= hit) blast(g, tx, gy - 40, t - hit, 0.8, fade);
                }
                if (t < 1800 && (t / 150) % 2 == 0) bigText(g, "UFO BOMBERS INBOUND", cx, 6, 2.0f, argb((int) (255 * fade), 120, 255, 150));
            }
            case 3 -> {
                double gp = Math.min(1.0, Math.max(0, (t - 1500) / 3500.0));
                for (int i = 0; i < 9; i++) {
                    int fx = (int) (w * (0.08 + 0.84 * i / 8.0));
                    line(g, fx, gy, fx + (i % 2 == 0 ? 18 : -18), (int) (gy + (h - gy) * gp), 1, argb((int) (255 * gp * fade), 255, 120, 20));
                    eruption(g, fx, gy, t - (2500 + i * 350L), 300 + i, 24, fade);
                }
                if (t < 2000 && (t / 150) % 2 == 0) bigText(g, "!!! EARTHQUAKE !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 160, 40));
            }
            default -> {
                double p = Math.min(1.0, t / 5200.0);
                int by = (int) (-30 + (gy - 60 + 30) * p * p);
                if (t < 5200) {
                    for (int k = 1; k <= 8; k++) circle(g, cx, by - k * 7, Math.max(1, 6 - k / 2), argb((int) (180 * (1 - k / 9.0) * fade), 255, 170, 60));
                    ellipse(g, cx, by, 8, 14, argb((int) (255 * fade), 60, 62, 70));
                    g.fill(cx - 8, by - 14, cx + 8, by - 10, argb((int) (255 * fade), 200, 40, 40));
                    ellipse(g, cx, gy, (int) (10 + 60 * p), Math.max(2, (int) (3 + 8 * p)), argb((int) (110 * fade), 0, 0, 0));
                    if ((t / 200) % 2 == 0) bigText(g, "!!! MEGA BOMB !!!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 70, 70));
                } else {
                    long e = t - 5200;
                    int rad = (int) Math.min(Math.max(w, h), e * 0.9);
                    circle(g, cx, gy - 20, rad, argb((int) (220 * Math.max(0, 1 - e / 1800.0) * fade), 255, 250, 230));
                    ring(g, cx, gy - 20, e * 0.9, 1.6, 0.5, (int) (220 * Math.max(0, 1 - e / 1800.0) * fade), 255, 255, 255);
                    flash(g, w, h, e, 700);
                }
            }
        }
        unshake(g);
        if (t >= boom) {
            long e = t - boom;
            String[] titles = {"CITY DESTROYED!", "NUCLEAR ANNIHILATION!", "ALIEN INVASION!", "EARTHQUAKE OF DOOM!", "MEGA BOMB!"};
            blast(g, cx, gy - 60, e, 2.0, fade);
            finale(g, a, t, e, w, h, fade, titles[mode], 255, 120, 40);
        }
    }

    // ---- 3B base: fake blue screen -> reboot into an insane galaxy
    static void bsodGalaxy(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        if (t < 3800) {
            bsod(g, a, w, h, t, fade, (int) Math.min(100, t / 32));
            if (t > 2800) glitch(g, w, h, t, (t - 2800) / 500.0, fade);
            return;
        }
        long e = t - 3800;
        if (e < 500) {
            g.fill(0, 0, w, h, argb((int) (255 * fade), 0, 0, 0));
            glitch(g, w, h, t, 3.0, fade);
            return;
        }
        space(g, w, h, t, fade, 245);
        double spin = t * 0.0007, R = Math.min(w, h) * 0.62;
        galaxy(g, cx, cy, t, R, spin, 0.55, 4, fade, 0);
        galaxy(g, cx, cy, t, R * 0.7, -spin * 1.4, 0.55, 3, fade, 1);
        galaxy(g, cx, cy, t, R * 0.4, spin * 2, 0.55, 2, fade, 2);
        float pulse = 1f + 0.15f * (float) Math.sin(t / 110.0);
        circle(g, cx, cy, (int) (28 * pulse), argb((int) (70 * fade), 255, 200, 255));
        circle(g, cx, cy, (int) (12 * pulse), argb((int) (255 * fade), 255, 255, 255));
        long ov = t - 7800;
        if (ov < 0) {
            if ((t / 250) % 2 == 0) bigText(g, "REBOOTING UNIVERSE...", cx, 20, 2.0f, argb((int) (255 * fade), 190, 150, 255));
        } else {
            finale(g, a, t, ov, w, h, fade, "GALAXY OVERLOAD!", 190, 140, 255);
        }
    }

    // ---- 3B v1: BSOD -> terminal hack
    static void bsodHack(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        long ov = 7800;
        if (t < 3000) {
            bsod(g, a, w, h, t, fade, (int) Math.min(100, t / 30));
            if (t > 2400) glitch(g, w, h, t, (t - 2400) / 300.0, fade);
            return;
        }
        int al = (int) (255 * fade);
        g.fill(0, 0, w, h, argb(al, 0, 0, 0));
        matrix(g, w, h, t, 0.45, fade);
        String[] lines = {"> rebooting kernel...", "> bypassing bounty firewall...", "> injecting donation payload...", "> ACCESS GRANTED"};
        int green = argb(al, 90, 255, 120);
        for (int i = 0; i < lines.length; i++) if (t >= 3200 + i * 900L) textL(g, lines[i], 12, 16 + i * 16, 1.4f, green);
        if (t >= 4500) {
            double p = Math.min(1.0, (t - 4500) / 2800.0);
            g.fill(12, 90, 12 + (int) ((w - 24) * p), 102, green);
            g.fill(12, 90, w - 12, 91, green);
            g.fill(12, 101, w - 12, 102, green);
            textL(g, "INJECTING " + a.name + " => BOUNTY " + (int) (p * 100) + "%", 12, 108, 1.2f, green);
        }
        if (t >= ov) finale(g, a, t, t - ov, w, h, fade, "BOUNTY HACKED!", 90, 255, 120);
    }

    // ---- 3B v2: error popup apocalypse
    static void popups(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2;
        long ov = 6500;
        int al = (int) (255 * fade);
        g.fill(0, 0, w, h, argb(al, 0, 128, 128));
        int n = (int) Math.min(80, t / 80);
        Random r = new Random(21);
        for (int i = 0; i < n; i++) {
            int px = r.nextInt(Math.max(1, w - 120)), py = r.nextInt(Math.max(1, h - 50));
            g.fill(px, py, px + 120, py + 46, argb(al, 192, 192, 192));
            g.fill(px + 2, py + 2, px + 118, py + 12, argb(al, 0, 0, 170));
            g.fill(px + 106, py + 3, px + 116, py + 11, argb(al, 200, 40, 40));
            textL(g, "ERROR", px + 4, py + 3, 0.7f, argb(al, 255, 255, 255));
            textL(g, a.name, px + 6, py + 17, 0.8f, argb(al, 0, 0, 0));
            textL(g, "BOUNTY OVERFLOW", px + 6, py + 30, 0.7f, argb(al, 170, 0, 0));
        }
        glitch(g, w, h, t, Math.min(4.0, t / 1500.0), fade);
        if (t < ov) {
            if ((t / 180) % 2 == 0) bigText(g, "SYSTEM ERROR x" + n, cx, 6, 2.0f, argb(al, 255, 255, 0));
        } else {
            finale(g, a, t, t - ov, w, h, fade, "SYSTEM OVERLOAD!", 255, 200, 80);
        }
    }

    // ---- 3B v3: galaxy collision
    static void galaxyCollision(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long hit = 4500;
        space(g, w, h, t, fade, 245);
        double R = Math.min(w, h) * 0.4, spin = t * 0.0008;
        if (t < hit) {
            double p = t / (double) hit, d = w * 0.42 * (1 - p * p);
            galaxy(g, (int) (cx - d), (int) (cy - d * 0.2), t, R, spin, 0.5, 3, fade, 0);
            galaxy(g, (int) (cx + d), (int) (cy + d * 0.2), t, R, -spin, 0.5, 3, fade, 1);
            if (t > 3000) circle(g, cx, cy, (int) ((t - 3000) / 30.0), argb((int) (90 * fade), 255, 255, 255));
            if ((t / 250) % 2 == 0) bigText(g, "GALAXIES ON COLLISION COURSE", cx, 6, 1.8f, argb((int) (255 * fade), 190, 150, 255));
        } else {
            long e = t - hit;
            galaxy(g, cx, cy, t, R * (1 + Math.min(1.0, e / 2000.0)), spin * 2, 0.6, 5, fade, 2);
            galaxy(g, cx, cy, t, R * 1.3, -spin, 0.6, 4, fade, 0);
            blast(g, cx, cy, e, 1.5, fade);
            ring(g, cx, cy, e * 0.5, 1.5, 0.9, (int) (200 * Math.max(0, 1 - e / 2500.0) * fade), 255, 255, 255);
            g.fill(cx - 3, 0, cx + 3, h, argb((int) (150 * Math.min(1.0, e / 600.0) * Math.max(0, 1 - e / 3500.0) * fade), 200, 230, 255));
            flash(g, w, h, e, 700);
            if (e >= 2500) finale(g, a, t, e - 2500, w, h, fade, "GALAXIES COLLIDE!", 255, 200, 120);
        }
    }

    // ---- 3B v4: matrix overload
    static void matrixOverload(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        Minecraft mc = Minecraft.getInstance();
        g.fill(0, 0, w, h, argb((int) (255 * fade), 0, 0, 0));
        matrix(g, w, h, t, 1.0, fade);
        if (t > 1200) {
            float ta = (float) Math.min(1.0, (t - 1200) / 800.0) * fade;
            g.fill(cx - w / 3, cy - 30, cx + w / 3, cy + 30, argb((int) (190 * ta), 0, 20, 0));
            float ns = Math.min(4f, w * 0.55f / Math.max(1, mc.font.width(a.name)));
            bigText(g, a.name, cx, cy - 24, ns, argb((int) (255 * ta), 120, 255, 150));
            bigText(g, "HAS BREACHED THE BOUNTY", cx, cy + 16, 1.6f, argb((int) (255 * ta), 120, 255, 150));
        }
        if (t > 4500) glitch(g, w, h, t, Math.min(5.0, (t - 4500) / 400.0), fade);
        if (t >= 6500) finale(g, a, t, t - 6500, w, h, fade, "MATRIX OVERLOAD!", 90, 255, 120);
    }

    // ---- 4B base: the sun goes supernova and swallows the solar system
    static void solar(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long boom = 5200;
        space(g, w, h, t, fade, 240);
        double pr = Math.min(1.0, t / (double) boom);
        int sr = (int) (16 + 30 * pr + 2 * Math.sin(t / 70.0));
        double rad = t >= boom ? (t - boom) * 0.45 : -1;
        int[] orb = {60, 100, 140, 180};
        int[][] pc = {{150, 150, 160}, {90, 160, 255}, {255, 120, 70}, {230, 200, 150}};
        shake(g, (t >= boom && t < boom + 1500) ? 16f * (1f - (t - boom) / 1500f) : 0f);
        for (int i = 0; i < 4; i++) {
            ring(g, cx, cy, orb[i], 1.0, 0.5, (int) (50 * fade), 200, 200, 255);
            double ang = t * 0.0016 / (1 + i * 0.5) + i * 1.7;
            int px = (int) (cx + Math.cos(ang) * orb[i]), py = (int) (cy + Math.sin(ang) * orb[i] * 0.5);
            if (rad < orb[i]) planet(g, px, py, 6 + i * 2, fade, pc[i][0], pc[i][1], pc[i][2]);
            else blast(g, px, py, (long) ((rad - orb[i]) / 0.45), 0.8, fade);
        }
        if (t < boom) {
            circle(g, cx, cy, sr * 2, argb((int) (60 * fade), 255, 150, 50));
            circle(g, cx, cy, sr, argb((int) (255 * fade), 255, (int) (200 - 120 * pr), (int) (60 - 30 * pr)));
            if (t > 2500 && (t / 200) % 2 == 0) bigText(g, "STAR DESTABILIZING...", cx, 6, 2.0f, argb((int) (255 * fade), 255, 160, 80));
        } else {
            long e = t - boom;
            int br = (int) Math.min(Math.max(w, h), sr + e * 0.6);
            circle(g, cx, cy, br, argb((int) (220 * Math.max(0, 1 - e / 2600.0) * fade), 255, 240, 200));
            ring(g, cx, cy, rad, 1.0, 0.5, (int) (200 * Math.max(0, 1 - e / 2600.0) * fade), 255, 255, 255);
        }
        unshake(g);
        if (t >= boom) {
            long e = t - boom;
            flash(g, w, h, e, 1200);
            if (e >= 1500) finale(g, a, t, e - 1500, w, h, fade, "STAR DESTROYED!", 255, 200, 120);
        }
    }

    // ---- 4B v1: chain of exploding stars
    static void starChain(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long mega = 7200;
        space(g, w, h, t, fade, 240);
        Random r = new Random(9);
        for (int i = 0; i < 8; i++) {
            int sx = (int) (w * (0.1 + 0.8 * r.nextDouble())), sy = (int) (h * (0.15 + 0.7 * r.nextDouble()));
            long e = t - (1200 + i * 650L);
            if (e < 0) {
                int pr = (int) (6 + 3 * Math.sin(t / 90.0 + i));
                circle(g, sx, sy, pr * 2, argb((int) (70 * fade), 255, 230, 150));
                circle(g, sx, sy, pr, argb((int) (255 * fade), 255, 255, 230));
            } else {
                blast(g, sx, sy, e, 1.6, fade);
                ring(g, sx, sy, e * 0.6, 1.0, 1.0, (int) (180 * Math.max(0, 1 - e / 2000.0) * fade), 255, 220, 150);
            }
        }
        if (t < mega && (t / 220) % 2 == 0) bigText(g, "CHAIN REACTION!", cx, 6, 2.0f, argb((int) (255 * fade), 255, 220, 120));
        if (t >= mega) {
            long e = t - mega;
            blast(g, cx, cy, e, 2.6, fade);
            finale(g, a, t, e, w, h, fade, "STARS ANNIHILATED!", 255, 200, 120);
        }
    }

    // ---- 4B v2: planets collide
    static void planetCollision(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long hit = 4800;
        space(g, w, h, t, fade, 240);
        if (t < hit) {
            double p = t / (double) hit, q = p * p;
            int ax = (int) (-60 + (cx - 10 + 60) * q), bx = (int) (w + 60 - (w + 60 - cx - 10) * q);
            int ay = cy + (int) (Math.sin(p * 6) * 20), by = cy - (int) (Math.sin(p * 6) * 20);
            for (int k = 1; k <= 10; k++) {
                int tax = (int) (-60 + (cx - 10 + 60) * Math.pow(Math.max(0, p - k * 0.02), 2));
                int tbx = (int) (w + 60 - (w + 60 - cx - 10) * Math.pow(Math.max(0, p - k * 0.02), 2));
                circle(g, tax, ay, Math.max(1, 12 - k), argb((int) (110 * (1 - k / 11.0) * fade), 120, 190, 255));
                circle(g, tbx, by, Math.max(1, 10 - k), argb((int) (110 * (1 - k / 11.0) * fade), 255, 150, 90));
            }
            planet(g, ax, ay, 34, fade, 60, 140, 255);
            planet(g, bx, by, 26, fade, 255, 90, 60);
            if ((t / 220) % 2 == 0) bigText(g, "COLLISION COURSE", cx, 6, 2.0f, argb((int) (255 * fade), 255, 200, 120));
        } else {
            long e = t - hit;
            shake(g, e < 900 ? 18f * (1f - e / 900f) : 0f);
            blast(g, cx, cy, e, 3.2, fade);
            particles(g, cx, cy, e, 13, 90, 0.1, 0.6, 0.00022, 3500, ROCK, fade, 6);
            particles(g, cx, cy, e, 14, 40, 0.05, 0.4, 0.0002, 3000, SPACE, fade, 4);
            ring(g, cx, cy, e * 0.7, 1.6, 0.9, (int) (200 * Math.max(0, 1 - e / 2500.0) * fade), 255, 255, 255);
            unshake(g);
            flash(g, w, h, e, 900);
            if (e >= 1700) finale(g, a, t, e - 1700, w, h, fade, "WORLDS COLLIDE!", 255, 200, 120);
        }
    }

    // ---- 4B v3: the Big Bang
    static void bigBang(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long bang = 2800;
        g.fill(0, 0, w, h, argb((int) (255 * fade), 0, 0, 0));
        if (t < bang) {
            int r = (int) (2 + (t / 2800.0) * 10 + 2 * Math.sin(t / 80.0));
            circle(g, cx, cy, r * 3, argb((int) (60 * fade), 255, 255, 255));
            circle(g, cx, cy, r, argb((int) (255 * fade), 255, 255, 255));
            if (t > 600) bigText(g, "IN THE BEGINNING...", cx, cy + 40, 2.0f, argb((int) (255 * Math.min(1.0, (t - 600) / 800.0) * fade), 200, 200, 255));
            return;
        }
        long e = t - bang;
        stars(g, w, h, t, fade, (int) Math.min(160, e / 10));
        for (int rg = 0; rg < 6; rg++) {
            double rad = Math.max(0, (e - rg * 180) * 0.9);
            int[] c = RAINBOW[rg];
            ring(g, cx, cy, rad, 1.4, 0.9, (int) (210 * fade * Math.max(0, 1 - rad / (w * 1.0))), c[0], c[1], c[2]);
        }
        particles(g, cx, cy, e, 31, 200, 0.05, 0.7, 0.0, 4000, RAINBOW, fade, 4);
        circle(g, cx, cy, (int) Math.max(0, 70 - e * 0.05), argb((int) (255 * fade), 255, 255, 255));
        if (e > 2200) {
            float ga = (float) Math.min(1.0, (e - 2200) / 1500.0) * fade;
            galaxy(g, (int) (w * 0.2), (int) (h * 0.3), t, 50, t * 0.001, 0.5, 3, ga, 0);
            galaxy(g, (int) (w * 0.8), (int) (h * 0.35), t, 50, -t * 0.001, 0.5, 3, ga, 1);
            galaxy(g, (int) (w * 0.25), (int) (h * 0.75), t, 50, t * 0.001, 0.5, 3, ga, 2);
            galaxy(g, (int) (w * 0.78), (int) (h * 0.78), t, 50, -t * 0.001, 0.5, 3, ga, 0);
        }
        flash(g, w, h, e, 1500);
        if (e >= 3500) finale(g, a, t, e - 3500, w, h, fade, "THE BIG BANG!", 255, 255, 255);
    }

    // ---- 4B v4: black hole devours a solar system
    static void devour(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2, cy = h / 2;
        long jets = 7600;
        space(g, w, h, t, fade, 240);
        int hr = (int) (18 + 14 * Math.min(1.0, t / 7000.0));
        double R = Math.min(w, h) * 0.5;
        shake(g, (t > 6200 && t < 7900) ? 4f + (t - 6200) / 200f : 0f);
        diskHole(g, cx, cy, t, R, hr, fade);
        int[][] pc = {{90, 160, 255}, {255, 120, 70}, {150, 150, 160}, {230, 200, 150}, {120, 220, 150}};
        for (int i = 0; i < 5; i++) {
            long s0 = 800 + i * 900L;
            double p = Math.min(1.0, Math.max(0, (t - s0) / 5500.0));
            if (t < s0) continue;
            if (p < 1.0) {
                double rr = R * Math.pow(1 - p, 1.2);
                double ang = i * 1.26 + t * 0.002 * (1 + 3 * p);
                int px = (int) (cx + Math.cos(ang) * rr * 1.5), py = (int) (cy + Math.sin(ang) * rr * 0.5);
                planet(g, px, py, Math.max(2, (int) (10 * (1 - p * 0.7))), fade, pc[i][0], pc[i][1], pc[i][2]);
            } else {
                particles(g, cx, cy, t - s0 - 5500, 60 + i, 20, 0.03, 0.25, 0.0, 700, SPACE, fade, 3);
            }
        }
        if (t < jets) {
            if ((t / 220) % 2 == 0) bigText(g, "THE SYSTEM IS BEING CONSUMED", cx, 6, 1.8f, argb((int) (255 * fade), 180, 140, 255));
        } else {
            long e = t - jets;
            double jf = Math.max(0, 1 - e / 2500.0);
            int jw = (int) ((14 + 10 * Math.sin(e / 40.0)) * jf);
            g.fill(cx - jw * 3, 0, cx + jw * 3, h, argb((int) (60 * jf * fade), 120, 200, 255));
            g.fill(cx - jw, 0, cx + jw, h, argb((int) (200 * jf * fade), 210, 240, 255));
            g.fill(cx - jw / 3, 0, cx + jw / 3, h, argb((int) (255 * jf * fade), 255, 255, 255));
            finale(g, a, t, e, w, h, fade, "EVERYTHING CONSUMED!", 190, 140, 255);
        }
        unshake(g);
    }

    // ---- 5B: THE COUNTDOWN (mode 0 warp, 1 reality tear, 2 BSOD shutdown, 3 planet, 4 city)
    static void countdownScene(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade, int mode) {
        int cx = w / 2, cy = h / 2, gy = (int) (h * 0.78);
        long start = 1000, step = 1500;
        int from = 5;
        long boom = start + step * from;
        boolean pre = t < boom;
        double prog = Math.max(0, Math.min(1.0, (t - start) / (double) (boom - start)));
        int idx = t < start ? 0 : (int) Math.min(from - 1, (t - start) / step);
        long e = t - boom;

        if (pre) shake(g, (float) (prog * prog * 14));
        switch (mode) {
            case 0 -> {
                space(g, w, h, t, fade, 235);
                warp(g, cx, cy, t, 0.4 + prog * 4, 150, fade);
            }
            case 1 -> {
                g.fill(0, 0, w, h, argb((int) (255 * fade), 4, 0, 10));
                glitch(g, w, h, t, 0.5 + prog * 4, fade);
                if (pre) {
                    int rw = (int) (2 + prog * 30);
                    g.fill(cx - rw, 0, cx + rw, h, argb((int) (70 * fade), 200, 230, 255));
                    bolt(g, cx, 0, cx, h, t / 80, (int) (1 + prog * 6), fade);
                } else {
                    int rw = (int) (e * 0.9);
                    g.fill(cx - rw, 0, cx + rw, h, argb((int) (255 * Math.max(0, 1 - e / 1200.0) * fade), 255, 255, 255));
                }
            }
            case 2 -> bsod(g, a, w, h, t, fade, pre ? (int) (prog * 99) : 100);
            case 3 -> {
                space(g, w, h, t, fade, 240);
                if (pre) {
                    planet(g, cx, cy, 64, fade, 70, 140, 230);
                    cracks(g, cx, cy, 64, prog, fade);
                    circle(g, cx, cy, (int) (8 + prog * 30), argb((int) (120 * prog * fade), 255, 150, 40));
                } else {
                    blast(g, cx, cy, e, 4.0, fade);
                    particles(g, cx, cy, e, 13, 90, 0.1, 0.6, 0.00022, 3500, ROCK, fade, 6);
                }
            }
            default -> {
                g.fill(0, 0, w, gy, argb((int) (255 * Math.min(1.0, t / 300.0) * fade), 12, 6, 22));
                stars(g, w, gy, t, fade, 100);
                city(g, w, h, gy, t, boom, 5, fade);
                for (int k = 0; k < from; k++) {
                    long ht = start + step * k + 1300;
                    int tx = (int) (w * (0.1 + 0.8 * new Random(700 + k).nextDouble()));
                    if (t >= ht - 1000 && t < ht) missile(g, tx - 80, -20, tx, gy - 40, (t - (ht - 1000)) / 1000.0, fade);
                    else if (t >= ht && pre) blast(g, tx, gy - 40, t - ht, 0.9, fade);
                }
                if (!pre) mushroom(g, cx, gy, e, 1.1, fade);
            }
        }
        if (pre) {
            if (idx >= 2 && (t / 250) % 2 == 0) g.fill(0, 0, w, h, argb((int) ((20 + idx * 12) * fade), 255, 0, 0));
            if (t < start && (t / 200) % 2 == 0) bigText(g, "DONATION DETECTED...", cx, cy - 8, 2.4f, argb((int) (255 * fade), 255, 255, 255));
            countdownDigit(g, cx, cy, t, start, step, from, fade);
            bigText(g, a.name, cx, 12, 2f, argb((int) (255 * fade), 255, 255, 255));
            double wb = Math.max(0, (t - (boom - 1000)) / 1000.0);
            g.fill(0, 0, w, h, argb((int) (140 * wb * fade), 255, 255, 255));
            unshake(g);
        } else {
            if (e < 350) bigText(g, "0", cx, cy - 48, 12f, argb((int) (255 * fade), 255, 255, 255));
            finale(g, a, t, e, w, h, fade, "COUNTDOWN COMPLETE!", 255, 215, 60);
        }
    }

    static void nuke(GuiGraphicsExtractor g, Alert a, long t, int w, int h, float fade) {
        int cx = w / 2;
        int al = (int) (255 * fade);

        // Phase 1: warning countdown
        if (t < 1700) {
            double pulse = 0.5 + 0.5 * Math.sin(t / 60.0);
            g.fill(0, 0, w, h, argb((int) (90 * pulse), 255, 0, 0));
            bigText(g, "!!! NUKE INCOMING !!!", cx, h / 2f - 20, 3.0f, argb(255, 255, 60, 60));
            bigText(g, a.name + " is dropping " + money(a.amount), cx, h / 2f + 20, 1.5f, argb(255, 255, 255, 255));
            return;
        }

        long e = t - 1700;
        // screen shake
        float sx = 0, sy = 0;
        if (e < 1200) {
            float amp = 14f * (1f - e / 1200f);
            sx = (float) ((Math.random() - 0.5) * amp);
            sy = (float) ((Math.random() - 0.5) * amp);
        }
        g.pose().pushMatrix();
        g.pose().translate(sx, sy);

        // backdrop
        g.fill(-20, -20, w + 20, h + 20, argb((int) (150 * fade), 40, 10, 0));

        int baseY = (int) (h * 0.80);
        double p = Math.min(1.0, e / 2600.0);
        int stemH = (int) (130 * p), capR = (int) (75 * p) + 5;
        int capY = baseY - stemH - (int) (capR * 0.5);

        // ground fire
        circle(g, cx, baseY, (int) (60 * p) + 8, argb((int) (230 * fade), 255, 120, 20));
        // stem
        for (int i = 0; i < stemH; i++) {
            int half = (int) (12 + 10 * (1 - i / Math.max(1.0, (double) stemH)));
            g.fill(cx - half, baseY - i - 1, cx + half, baseY - i, argb((int) (230 * fade), 210, 90 + i / 2, 20));
        }
        // cap
        circle(g, cx, capY, capR, argb((int) (235 * fade), 230, 90, 15));
        circle(g, cx - capR / 4, capY - capR / 5, (int) (capR * 0.7), argb((int) (235 * fade), 255, 160, 40));
        circle(g, cx - capR / 3, capY - capR / 3, (int) (capR * 0.35), argb((int) (240 * fade), 255, 235, 150));

        // shockwave rings
        for (int ring = 0; ring < 2; ring++) {
            double rad = Math.max(0, (e - ring * 250) * 0.9);
            if (rad <= 0 || rad > w) continue;
            int ra = (int) (200 * fade * Math.max(0, 1 - rad / (w * 0.9)));
            for (int i = 0; i < 360; i += 3) {
                double ang = Math.toRadians(i);
                int x = (int) (cx + Math.cos(ang) * rad * 1.5);
                int y = (int) (baseY + Math.sin(ang) * rad * 0.35);
                g.fill(x, y, x + 3, y + 2, argb(ra, 255, 220, 150));
            }
        }

        // text
        if (e > 600) {
            float ta = (float) Math.min(1.0, (e - 600) / 600.0) * fade;
            int tal = (int) (255 * ta);
            float pulse = 1f + 0.06f * (float) Math.sin(t / 100.0);
            bigText(g, "BOUNTY NUKED", cx, 28, 2.6f, argb(tal, 255, 70, 40));
            bigText(g, a.name, cx, 62, 3.2f * pulse, argb(tal, 255, 255, 255));
            bigText(g, "+" + money(a.amount), cx, 100, 4.0f * pulse, argb(tal, 255, 215, 60));
        }
        g.pose().popMatrix();

        // white flash on detonation
        if (e < 1000) {
            g.fill(0, 0, w, h, argb((int) (255 * (1 - e / 1000.0)), 255, 255, 255));
        }
    }
}
