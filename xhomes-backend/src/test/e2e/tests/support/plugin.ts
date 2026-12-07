import { poll } from '@plugwright/runner';
import type { PlayerWrapper, ServerWrapper } from '@plugwright/runner';

// Shared helpers for the xHomes specs. The servers are configured by the plugwright
// block in xhomes-backend/build.gradle: the bundled config.yml with debug logging, SQLite
// storage, and the XHomesE2E helper plugin for permissions and config changes.

/** What `/xh info` names the platform, by plugwright environment (see build.gradle). */
export const PLATFORMS: Record<string, string> = { local: 'Paper', folia: 'Folia', spigot: 'Spigot' };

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

/** Grants (or revokes) a permission through the e2e helper plugin. */
export async function setPermission(server: ServerWrapper, player: PlayerWrapper, permission: string,
                                    value: boolean): Promise<void> {
    const reply = await run(server, `xhomese2e perm ${player.username} ${permission} ${value}`);
    if (!reply.includes(`${permission}=${value}`)) {
        throw new Error(`Could not set ${permission}=${value} on ${player.username}: ${reply}`);
    }
}

/** Sets a value in xHomes's config (plugins/XHomes/config.yml) through the helper plugin, then reloads. */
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
