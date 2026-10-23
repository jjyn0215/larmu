import { describe, expect, it } from 'vitest';
import { ApiClient } from '../api';
import { error, fakeFetch } from '../api/testing';
import { serverRingerRegistration } from './registration';

const ME = 'd0000000-0000-4000-8000-0000000000b1';
const OTHER = 'd0000000-0000-4000-8000-0000000000b2';
const web = (deviceId: string, current: boolean, ringerEnabled: boolean) => ({
  deviceId, platform: 'WEB', alarmEnabled: false, capabilities: [], hasPushToken: false, createdAt: '2026-10-20T00:00:00Z', current, ringerEnabled,
  displayName: current ? undefined : '회사 PC', lastSeenAt: '2026-10-20T00:00:00Z',
});
const list = (rows: unknown[]) => ({ body: { devices: rows, activeAlarmDevices: 0, alarmDeviceLimit: 3, activeWebRingers: 1, webRingerLimit: 1, webSessionLimit: 1 } });

describe('S1-d ringer registration (PUT /devices/{id}/ringer)', () => {
  it('turns this browser’s own row on (CSRF, key); reads it back from GET /devices', async () => {
    let on = false;
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } }
      : r.path === '/devices' ? list([web(ME, true, on)])
      : r.method === 'PUT' ? (on = (r.body as { enabled: boolean }).enabled, { body: web(ME, true, on) }) : { status: 404, body: error('NOT_FOUND') }));
    const reg = serverRingerRegistration(new ApiClient({ fetch: fetcher }));
    expect(await reg.status()).toEqual({ deviceId: ME, enabled: false });
    expect(await reg.register()).toEqual({ ok: true, deviceId: ME });
    const put = seen.find((r) => r.method === 'PUT')!;
    expect(put).toMatchObject({ path: `/devices/${ME}/ringer`, body: { enabled: true } });
    expect(put.headers).toMatchObject({ 'X-CSRF-Token': 'c' });
    expect(put.headers['Idempotency-Key']).toBeDefined();
    expect(await reg.status()).toEqual({ deviceId: ME, enabled: true });
    expect(await reg.unregister()).toEqual({ ok: true });
    expect(on).toBe(false);
  });

  it('422 RINGER_LIMIT_EXCEEDED gives the browsers ringing now; turning one off is PUT enabled:false on its row', async () => {
    const { fetcher, seen } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } }
      : r.path === '/devices' ? list([web(ME, true, false), web(OTHER, false, true)])
      : r.path === `/devices/${ME}/ringer` ? { status: 422, body: { ...error('RINGER_LIMIT_EXCEEDED'), activeRingers: [web(OTHER, false, true)] } }
      : { body: web(OTHER, false, false) }));
    const reg = serverRingerRegistration(new ApiClient({ fetch: fetcher }));
    const r = await reg.register();
    expect(r).toMatchObject({ ok: false, reason: 'limit', code: 'RINGER_LIMIT_EXCEEDED', limit: 1 });
    expect(r.ok === false && r.reason === 'limit' ? r.activeRingers.map((d) => d.displayName) : []).toEqual(['회사 PC']);
    expect(await reg.turnOff(OTHER)).toEqual({ ok: true });
    expect(seen.at(-1)).toMatchObject({ method: 'PUT', path: `/devices/${OTHER}/ringer`, body: { enabled: false } });
  });

  it('turning off without an answer is reported (the caller says so and offers a retry)', async () => {
    const { fetcher } = fakeFetch((r) => (r.path === '/sessions/csrf' ? { body: { csrfToken: 'c' } } : r.path === '/devices' ? list([web(ME, true, true)]) : 'offline'));
    expect(await serverRingerRegistration(new ApiClient({ fetch: fetcher })).unregister()).toMatchObject({ ok: false });
  });
});
