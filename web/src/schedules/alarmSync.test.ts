// @vitest-environment jsdom
import { afterEach, describe, expect, it } from 'vitest';
import { announceAlarmsChanged, announceServerChange, resetAlarmSync, subscribeAlarmsChanged, type ChangeSource } from './alarmSync';

/** web-check bug 6: which tab hears what, and what crosses the channel (no alarm data). */
describe('alarm changes between the tabs of a browser', () => {
  afterEach(() => resetAlarmSync());
  const settle = () => new Promise((r) => setTimeout(r, 30));

  it('a write here: this tab hears `here`, the others `tab`; the server’s change: every tab hears `server`', async () => {
    const heard: ChangeSource[] = [];
    subscribeAlarmsChanged((s) => heard.push(s));
    const other = new BroadcastChannel('larmu:alarms');
    const crossed: unknown[] = [];
    other.onmessage = (e) => crossed.push(e.data);
    try {
      announceAlarmsChanged();
      announceServerChange();
      await settle();
      expect(heard).toEqual(['here', 'server']);
      expect(crossed).toEqual([{ type: 'alarmsChanged' }, { type: 'alarmsChanged', source: 'server' }]);
      other.postMessage({ type: 'alarmsChanged' });
      other.postMessage({ type: 'alarmsChanged', source: 'server' });
      other.postMessage({ type: 'somethingElse' });
      await settle();
      expect(heard).toEqual(['here', 'server', 'tab', 'server']);
    } finally {
      other.close();
    }
  });
});
