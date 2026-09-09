package com.modeguard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.bukkit.GameMode;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.junit.jupiter.api.Test;

class ModePolicyTest {

    private final ModePolicy policy = new ModePolicy(Set.of("CREATIVE", "SPECTATOR"));

    @Test
    void acceptsOnlyTheCanonicalGameModeArguments() {
        assertNull(policy.parseMode("CrEaTiVe"));
        assertEquals("survival", policy.parseMode("survival"));
        assertNull(policy.parseMode("c"));
        assertNull(policy.parseMode("1"));
        assertNull(policy.parseMode("sp"));
    }

    @Test
    void switcherRequiresPermissionForEveryMode() {
        assertEquals(ModePolicy.ChangeDecision.REQUIRE_PERMISSION, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER, "survival", true, true));
        assertEquals(ModePolicy.ChangeDecision.REQUIRE_PERMISSION, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER, "creative", true, true));
    }

    @Test
    void programmaticChangesOnlyProtectConfiguredModes() {
        assertEquals(ModePolicy.ChangeDecision.REQUIRE_PERMISSION, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.PLUGIN, "creative", true, true));
        assertEquals(ModePolicy.ChangeDecision.ALLOW, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.PLUGIN, "survival", true, true));
        assertEquals(ModePolicy.ChangeDecision.REQUIRE_PERMISSION, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.COMMAND, "spectator", true, true));
    }

    @Test
    void defaultModeOptionCannotBypassGuardedModes() {
        assertEquals(ModePolicy.ChangeDecision.REQUIRE_PERMISSION, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE, "creative", true, true));
        assertEquals(ModePolicy.ChangeDecision.ALLOW, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE, "survival", true, true));
        assertEquals(ModePolicy.ChangeDecision.REQUIRE_PERMISSION, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.DEFAULT_GAMEMODE, "survival", false, true));
    }

    @Test
    void commandEventsFailClosedUntilTheCommandShellIsReady() {
        assertEquals(ModePolicy.ChangeDecision.DENY_COMMAND_LAYER_UNAVAILABLE,
                policy.decideChange(PlayerGameModeChangeEvent.Cause.COMMAND,
                        "survival", true, false));
        assertEquals(ModePolicy.ChangeDecision.DENY_COMMAND_LAYER_UNAVAILABLE,
                policy.decideChange(PlayerGameModeChangeEvent.Cause.COMMAND,
                        "creative", true, false));
    }

    @Test
    void hardcoreDeathIsAnExplicitSystemException() {
        assertEquals(ModePolicy.ChangeDecision.ALLOW, policy.decideChange(
                PlayerGameModeChangeEvent.Cause.HARDCORE_DEATH, "spectator", true, true));
    }

    @Test
    void onlyHardcoreDeathToSpectatorCreatesThePersistentExemption() {
        assertTrue(policy.shouldMarkHardcoreDeath(true,
                PlayerGameModeChangeEvent.Cause.HARDCORE_DEATH, GameMode.SPECTATOR));
        assertFalse(policy.shouldMarkHardcoreDeath(false,
                PlayerGameModeChangeEvent.Cause.HARDCORE_DEATH, GameMode.SPECTATOR));
        assertFalse(policy.shouldMarkHardcoreDeath(true,
                PlayerGameModeChangeEvent.Cause.PLUGIN, GameMode.SPECTATOR));
        assertFalse(policy.shouldMarkHardcoreDeath(true,
                PlayerGameModeChangeEvent.Cause.HARDCORE_DEATH, GameMode.SURVIVAL));
    }

    @Test
    void persistedHardcoreExemptionRequiresCurrentHardcoreSpectatorState() {
        assertTrue(policy.shouldHonorHardcoreDeathExemption(
                true, GameMode.SPECTATOR, true));
        assertFalse(policy.shouldHonorHardcoreDeathExemption(
                false, GameMode.SPECTATOR, true));
        assertFalse(policy.shouldHonorHardcoreDeathExemption(
                true, GameMode.SURVIVAL, true));
        assertFalse(policy.shouldHonorHardcoreDeathExemption(
                true, GameMode.SPECTATOR, false));
    }
}
