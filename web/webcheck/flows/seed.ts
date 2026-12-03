/** Seed data through the API (as the Android app would make it): schedules, a group with a second member, group alarms. */
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { Phone, RUN, sid } from './support';

export const TODAY = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul' }).format(new Date());
export const addDays = (d: string, n: number) => new Date(Date.parse(`${d}T00:00:00Z`) + n * 86_400_000).toISOString().slice(0, 10);
export const rule = (localTime: string, weekdays: number, extra: Partial<{ startDate: string; endDate: string; enabled: boolean; zoneId: string }> = {}) =>
  ({ localTime, weekdays, zoneId: 'Asia/Seoul', startDate: TODAY, ...extra });
/** bit0 = Monday … bit6 = Sunday. */
export const WEEKDAYS = 0b0011111, WEEKEND = 0b1100000, EVERY = 0b1111111;

export async function personal(phone: Phone, title: string, schedule: ReturnType<typeof rule>) {
  const r = await phone.send('POST', 'alarms', { scope: 'PERSONAL', title, schedule });
  if (r.status >= 300) throw new Error(`alarm ${title}: ${r.status} ${JSON.stringify(r.body)}`);
  return r.body.definition.alarmId as string;
}
export async function groupAlarm(phone: Phone, groupId: string, title: string, schedule: ReturnType<typeof rule>) {
  const r = await phone.send('POST', 'alarms', { scope: 'GROUP', groupId, title, schedule });
  if (r.status >= 300) throw new Error(`group alarm ${title}: ${r.status} ${JSON.stringify(r.body)}`);
  return r.body.definition.alarmId as string;
}
export async function group(phone: Phone, name: string, color = 2) {
  const r = await phone.send('POST', 'groups', { name, color });
  if (r.status >= 300) throw new Error(`group ${name}: ${r.status} ${JSON.stringify(r.body)}`);
  return (r.body.groupId ?? r.body.group?.groupId) as string;
}
export async function invite(phone: Phone, groupId: string, maxUses = 1) {
  const r = await phone.send('POST', `groups/${groupId}/invites`, { ttlHours: 168, maxUses });
  if (r.status >= 300) throw new Error(`invite: ${r.status} ${JSON.stringify(r.body)}`);
  return r.body.token as string;
}
export async function join(phone: Phone, token: string) {
  const r = await phone.send('POST', 'invites/accept', { token });
  if (r.status >= 300) throw new Error(`accept: ${r.status} ${JSON.stringify(r.body)}`);
  return r.body;
}

export interface Seeded { owner: string; mate: string; groupId: string; alarms: Record<string, string> }

/** The design captures' account: a few schedules of every kind and a group with a second member (once per run). */
export async function seedDesigner(): Promise<Seeded> {
  const file = `${RUN}/seed-designer.json`;
  if (existsSync(file)) return JSON.parse(readFileSync(file, 'utf8')) as Seeded;
  const owner = sid('designer'), mate = sid('mate');
  const me = await Phone.enrolled(owner, '김하늘');
  const other = await Phone.enrolled(mate, '이도윤');
  const alarms: Record<string, string> = {};
  alarms.wake = await personal(me, '아침 기상', rule('07:00', WEEKDAYS));
  alarms.weekend = await personal(me, '주말 늦잠', rule('09:30', WEEKEND));
  alarms.pill = await personal(me, '비타민 먹기', rule('21:15', EVERY, { enabled: false }));
  alarms.once = await personal(me, '병원 예약', rule('08:15', 0, { startDate: addDays(TODAY, 2) }));
  alarms.spent = await personal(me, '택배 받기', rule('00:05', 0, { startDate: TODAY }));
  const g = await group(me, '우리 가족', 2);
  await join(other, await invite(me, g));
  alarms.family = await groupAlarm(me, g, '가족 아침 식사', rule('07:30', EVERY));
  alarms.trash = await groupAlarm(me, g, '분리수거', rule('20:00', 0b0000100));
  const seeded = { owner, mate, groupId: g, alarms };
  writeFileSync(file, JSON.stringify(seeded, null, 1));
  return seeded;
}
