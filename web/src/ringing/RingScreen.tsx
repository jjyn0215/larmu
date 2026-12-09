import type { ApiClient } from '../api';
import { Dialog } from '../components/Dialog';
import { Icon } from '../components/Icon';
import { Segmented } from '../components/Segmented';
import { useI18n } from '../i18n/I18nProvider';
import type { CommandOutcome, RingCommand } from './commands';
import type { RingingRound } from './ledger';
import type { AudioPort } from './sound';
import { useRingRound } from './useRingRound';

export { outcomeProblem, usePhoneApplied } from './useRingRound';

/** The lengths −/+ step through and what fits (ledger.ts: the leader checks the same rule again when it carries a snooze out). */
export { SNOOZE_STEPS, snoozeFit } from './ledger';

const TOP_LAYER = { zIndex: 'var(--layer-ring)' } as const;

/**
 * The web ring screen, after the app's 울림 화면 D (user decision 2026-12-03; design/ring-ux, PRD 4 울림 화면 원칙): the name
 * small, the planned time in one big line (web-check bug 1: never the server's whole `localLabel` with its date), the date
 * under it, a round 끄기, and N분 뒤 다시 with −/+ (this snooze only, 1–30 minutes before the occurrence closes); the snoozes
 * left under it once one is used, 더 미룰 수 없어요 in its place when none is. Where it acts is one line: 이 브라우저만 (the
 * default, PRD: the web's) or 내 기기 모두 (SELF on the server, online only). The web never sends a group action (FR-030,
 * server 403), so nothing reaches the group and nothing is held: the app's 나만 hold is for actions that go to the group only.
 * Several ringing: one at a time with 이어서 {time} {name} on top (no dismiss-all, as the app). An `alertdialog` only its
 * buttons end (no Esc, no scrim), focus first on the title. Every tab of the browser shows it; the leader carries out presses.
 * Last, small: a backup alarm that rings only while the tab, browser and PC are awake (PRD 11, the status bar's `web.top.on`).
 */
export function RingScreen({ api, rounds, clockOffsetMs = 0, audio, soundOutput, run, top = false }: {
  api: ApiClient;
  rounds: RingingRound[];
  /** Server time minus this PC's clock (the leader's view): the lengths that fit are counted on the server's time (Codex M4). */
  clockOffsetMs?: number;
  audio: AudioPort;
  /** Sound is played (W9 flag); otherwise the page's sound state is not this screen's concern. */
  soundOutput: boolean;
  run(command: RingCommand): Promise<CommandOutcome>;
  /** Shown in web v4's frame (its module not there in time): on the top layer, over B2's dialogs (ds/layers.css). */
  top?: boolean;
}) {
  const { t } = useI18n();
  const round = useRingRound({ api, rounds, clockOffsetMs, audio, run });
  if (!round) return null;
  const { title, group, upNext, main, time, date, sound, busy, scope, setScope, again, againLabel, used, left, canSnooze, shorter, longer, said, stop, snooze } = round;
  const ap = time.ap ? <span className="wr-ap">{time.ap}</span> : null;

  return (
    <Dialog open role="alertdialog" dismissible={false} initialFocus="title" className="wring" layerStyle={top ? TOP_LAYER : undefined}
      title={<>
        <span className="wr-name">{title}</span>
        {group ? <span className="wr-group">{group.name}</span> : null}
        <span className="wr-time num">{time.apFirst ? ap : null}<span className="wr-hm">{time.main}</span>{time.apFirst ? null : ap}</span>
        <span className="wr-date">{date}</span>
      </>}>
      {upNext ? <p className="wr-next">{upNext}</p> : null}
      {main.lateMinutes > 0 ? <p className="wr-late"><Icon name="clock" size={18} />{t('web.wr.lateShort', { n: main.lateMinutes })}</p> : null}
      {main.resumed ? <p className="wr-late"><Icon name="sync" size={18} />{t('wr.resumed')}</p> : null}
      {soundOutput && sound === 'locked' ? (
        <button type="button" className="wr-sound" onClick={() => { void audio.unlock(); }}>
          <Icon name="volume" size={18} /><span><b>{t('wr.soundOn')}</b></span>
        </button>
      ) : null}
      <button type="button" className="wr-stop" disabled={busy} onClick={stop}>
        <span className="wr-stop-disc" aria-hidden="true"><Icon name="close" size={30} /></span>
        <span className="wr-stop-label">{t('app.ring.stop')}</span>
      </button>
      {canSnooze ? (
        <div className="wr-again">
          <div className="wr-pill">
            <button type="button" className="wr-step" disabled={busy || !shorter} aria-label={t('app.ring.shorter')}
              onClick={() => shorter?.()}><Icon name="minus" size={18} /></button>
            <button type="button" className="wr-snooze" disabled={busy} onClick={snooze} aria-label={againLabel}>{again}</button>
            <button type="button" className="wr-step" disabled={busy || !longer} aria-label={t('app.ring.longer')}
              onClick={() => longer?.()}><Icon name="plus" size={18} /></button>
          </div>
          {used ? <p className="wr-left" aria-hidden="true">{t('app.ring.left', { n: left })}</p> : null}
        </div>
      ) : <p className="wr-nomore">{t('app.ring.noMore')}</p>}
      <p className="sr-only" aria-live="polite">{said}</p>
      <div className="wr-scope">
        <Segmented label={t('web.wr.scope')} value={scope} onChange={setScope}
          options={[{ value: 'here', label: t('wr.scopeHere') }, { value: 'all', label: t('web.wr.scopeAll') }]} />
      </div>
      {/* PRD 11 웹 보조 울림 과신: the ring screen says it too, in the status bar's words, one small line. */}
      <p className="wr-backup">{t('web.top.on')}</p>
    </Dialog>
  );
}
