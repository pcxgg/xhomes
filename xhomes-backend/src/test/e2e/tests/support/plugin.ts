import { expect, poll, sleep } from '@plugwright/runner';
import type { PlayerWrapper, ServerWrapper } from '@plugwright/runner';

// Shared helpers for the xHomes specs. The servers are configured by the plugwright
// block in xhomes-backend/build.gradle: the bundled config.yml with debug logging, SQLite
// storage, and the XHomesE2E helper plugin for permissions and config changes.
//
// Every test gets a bot of its own with a new name, so a test starts with a player new to the
// plugin: no rows, no cooldowns, nothing left by an earlier test. Do not rely on a name
// carrying over from one test to the next; within a test, player.rejoin() keeps the name.

/** What `/xh info` names the platform, by the platform the environment runs (`server.platform`). */
export const PLATFORMS: Record<string, string> = { paper: 'Paper', folia: 'Folia', spigot: 'Spigot' };

/** Runs a console command and returns its reply without legacy colour codes. */
export async function run(server: ServerWrapper, command: string): Promise<string> {
    return (await server.execute(command)).replace(/§[0-9a-fk-orx]/gi, '');
}

/** Runs a console command until its reply contains `expected`; returns that reply. */
export async function runUntil(server: ServerWrapper, command: string, expected: string | RegExp,
                               timeoutMs = 10_000): Promise<string> {
    let last = '';
    return poll(async () => {
        last = await run(server, command);
        const match = typeof expected === 'string' ? last.includes(expected) : expected.test(last);
        return match ? last : undefined;
    }, { timeout: timeoutMs, message: () => `/${command} never answered ${expected}; last reply: ${last}` });
}

/**
 * Pause between one bot's commands. The server kicks a player who sends about ten commands in
 * quick succession ("Kicked for spamming"), which ends the test with a lost connection rather
 * than a failed assertion; half a second apart, a test can send as many as it needs.
 */
export const COMMAND_SPACING_MS = 500;
const lastCommandAt = new Map<string, number>();

/**
 * Sends a command (or chat line) as the bot, paced by {@link COMMAND_SPACING_MS}, and waits for
 * a reply containing `expected`. Use it for every command a bot sends; `player.chat` directly
 * is fine only for a test that sends a few.
 */
export async function command(player: PlayerWrapper, line: string, expected: string | RegExp,
                              timeoutMs = 10_000): Promise<void> {
    const wait = (lastCommandAt.get(player.username) ?? 0) + COMMAND_SPACING_MS - Date.now();
    if (wait > 0) {
        await sleep(wait);
    }
    lastCommandAt.set(player.username, Date.now());
    const since = player.getMessageBufferIndex();
    player.chat(line);
    await expect(player).toHaveReceivedMessage(expected, { since, timeout: timeoutMs });
}

/**
 * What the server suggests to the bot's client for `text` (a command line as typed, such as
 * `/<command> Al`): the suggestions the client would show for the last word.
 */
export async function suggestions(player: PlayerWrapper, text: string): Promise<string[]> {
    const matches: unknown[] = await player.bot.tabComplete(text, false, false, 5_000);
    return matches.map(match => typeof match === 'string' ? match : String((match as { match: string }).match));
}

/** Grants (or revokes) a permission through the e2e helper plugin. */
export async function setPermission(server: ServerWrapper, player: PlayerWrapper, permission: string,
                                    value: boolean): Promise<void> {
    const reply = await run(server, `xhomese2e perm ${player.username} ${permission} ${value}`);
    if (!reply.includes(`${permission}=${value}`)) {
        throw new Error(`Could not set ${permission}=${value} on ${player.username}: ${reply}`);
    }
}

/** Sets a value in xHomes's config (plugins/xHomes/config.yml) through the helper plugin, then reloads. */
export async function setConfig(server: ServerWrapper, path: string, value: string): Promise<void> {
    const reply = await run(server, `xhomese2e config ${path} ${value}`);
    if (!reply.includes(`e2e-config ${path}=${value}`)) {
        throw new Error(`Could not set ${path}=${value}: ${reply}`);
    }
    const reload = await run(server, 'xh reload');
    if (!reload.includes('xHomes reloaded.')) {
        throw new Error(`/xh reload failed: ${reload}`);
    }
}

// ------------------------------------------------------------------ load (test kit)

/**
 * The player commands the load and soak runs send (on-demand/load.spec.ts, soak.spec.ts): the
 * ones players use most. Each bot sends one at random at most every 3 seconds; /sethome moves the
 * bot's default home each time (a database write), /home teleports to it, /homes reads them.
 */
export const LOAD_COMMANDS = ['/sethome', '/home', '/homes'];
