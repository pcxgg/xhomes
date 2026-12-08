import { createHash } from 'node:crypto';
import { createServer } from 'node:http';
import type { Server } from 'node:http';
import { expect, test } from '@plugwright/runner';
import type { ServerWrapper } from '@plugwright/runner';
import { command, run, setPermission } from './support/plugin.js';

// The PCX service (api.pcx.sh), end to end. Each e2e server is started with xhomes.service.url
// pointing at a local port of xHomes's own block where nothing listens (see build.gradle), so
// the server starts and runs with the service unreachable and never reaches the real one. The
// second test answers on that port with a stand-in, the way api.pcx.sh would.

const RECORD = JSON.stringify({
    name: 'xHomes', latest: '99.0.0', latest_url: 'https://example.org/get',
    announcements: [], compatibility: { minecraft: {} }, unsafe_versions: [],
    changelog: [{ version: '99.0.0', date: '2026-12-05', notes: ['Faster homes.'] }],
});
const GERMAN = 'home-teleported: "<green>Willkommen in <white><home></white>."\n';

/** The port the server looks for the service on, from the system property it was started with. */
async function servicePort(server: ServerWrapper): Promise<number> {
    const reply = await run(server, 'xhomese2e property xhomes.service.url');
    const match = /e2e-property xhomes\.service\.url=http:\/\/127\.0\.0\.1:(\d+)/.exec(reply);
    if (!match) {
        throw new Error(`The server was not started with a local xhomes.service.url: ${reply}`);
    }
    return Number(match[1]);
}

/** A stand-in for api.pcx.sh on `port`; every request is recorded in `requests`. */
async function standIn(port: number, requests: string[]): Promise<Server> {
    const stub = createServer((request, response) => {
        let body = '';
        request.on('data', chunk => { body += chunk; });
        request.on('end', () => {
            requests.push(`${request.method} ${request.url} ${request.headers['user-agent']} ${body.length}`);
            if (request.url === '/v1/plugins/xhomes') {
                response.writeHead(200, { 'Content-Type': 'application/json' });
                response.end(RECORD);
            } else if (request.url === '/v1/plugins/xhomes/translations/de') {
                response.writeHead(200, {
                    'Content-Type': 'text/yaml; charset=utf-8',
                    'X-Pcx-Sha256': createHash('sha256').update(GERMAN, 'utf8').digest('hex'),
                });
                response.end(GERMAN);
            } else {
                response.writeHead(404, { 'Content-Type': 'application/json' });
                response.end('{"error":{"code":"not_found"}}');
            }
        });
    });
    await new Promise<void>((resolve, reject) => {
        stub.once('error', reject);
        stub.listen(port, '127.0.0.1', () => resolve());
    });
    return stub;
}

test('with the service unreachable xHomes runs as usual and says so when asked', async ({ player, server }) => {
    await expect(await run(server, 'xh info')).toContain('PCX service: on');
    await setPermission(server, player, 'xhomes.changelog', true);
    await command(player, '/xh changelog', 'The PCX service could not be reached');
    await command(player, '/xh set base', 'Home base set.');
    await command(player, '/xh home base', 'Welcome to base.');
});

test('/xh changelog and language download ask the service and nothing else', async ({ player, server }) => {
    const requests: string[] = [];
    const stub = await standIn(await servicePort(server), requests);
    try {
        await setPermission(server, player, 'xhomes.changelog', true);
        await setPermission(server, player, 'xhomes.language', true);

        await command(player, '/xh changelog', '99.0.0 2026-12-05');
        await expect(player).toHaveReceivedMessage('- Faster homes.');
        await command(player, '/xh language download de', 'Saved messages_de.yml');

        // Two anonymous GETs: the plugin's name and version in the User-Agent, no body.
        if (requests.length !== 2 || !requests.every(line => /^GET \S+ XHomes\/\S+ 0$/.test(line))) {
            throw new Error(`Unexpected requests to the service: ${JSON.stringify(requests)}`);
        }
    } finally {
        await new Promise<void>(resolve => stub.close(() => resolve()));
    }
});
