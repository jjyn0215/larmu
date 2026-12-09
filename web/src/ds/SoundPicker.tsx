import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import { useT } from '../i18n/I18nProvider';
import { playPreview, stopPreview } from '../ringing/sound';
import { Icon } from './Icon';
import { Overlay, useOverlay } from './Overlay';
import { opensOn, PickButton, type Option } from './Select';

/**
 * The sound list with a preview button on each row (web v4 plan 2.2 C4; previews through ringing/sound.ts, sound-plan 7). A
 * choice is kept at once; Done or Escape closes it (focus on the button). Inside, ↑ ↓ ← → move the choice (radio group), Tab
 * goes to the preview buttons and Done and stays inside the list (the popover too). A preview plays a few seconds; pressing
 * it again, another one, or closing stops it.
 */
export interface SoundPickerProps<V extends string> {
  label: string;
  labelledBy?: string;
  id?: string;
  value: V;
  options: readonly Option<V>[];
  onChange: (value: V) => void;
  size?: 'lg';
  disabled?: boolean;
  /** Plays a preview (default: ringing/sound.ts playPreview); false when it could not start. */
  preview?: (value: V) => Promise<boolean>;
  stop?: () => void;
}

const PREVIEW_MS = 4000;

export function SoundPicker<V extends string>({ label, labelledBy, id, value, options, onChange, size, disabled, preview = playPreview, stop = stopPreview }: SoundPickerProps<V>) {
  const t = useT();
  const auto = useId();
  const buttonId = id ?? `snd${auto}`;
  const groupId = `${buttonId}-g`;
  const button = useRef<HTMLButtonElement>(null);
  const checked = useRef<HTMLInputElement>(null);
  const group = useRef<HTMLDivElement>(null);
  const overlay = useOverlay(button);
  const [playing, setPlaying] = useState<V | null>(null);
  const timer = useRef(0);
  const current = options.find((o) => o.value === value) ?? options[0];

  const quiet = () => { window.clearTimeout(timer.current); stop(); setPlaying(null); };
  useEffect(() => () => { window.clearTimeout(timer.current); }, []);
  useEffect(() => { if (!overlay.open) quiet(); }, [overlay.open]);

  const play = (v: V) => {
    if (playing === v) { quiet(); return; }
    quiet();
    setPlaying(v);
    void preview(v).then((ok) => {
      if (!ok) { setPlaying((p) => (p === v ? null : p)); return; }
      timer.current = window.setTimeout(() => setPlaying((p) => (p === v ? null : p)), PREVIEW_MS);
    });
  };
  const onGroupKey = (e: KeyboardEvent<HTMLDivElement>) => {
    const dir = ({ ArrowDown: 1, ArrowRight: 1, ArrowUp: -1, ArrowLeft: -1 } as Record<string, number>)[e.key];
    if (!dir || !(e.target as HTMLElement).matches('input[type="radio"]')) return;
    e.preventDefault();
    const usable = options.filter((o) => !o.disabled);
    const at = usable.findIndex((o) => o.value === value);
    const next = usable[(at + dir + usable.length) % usable.length];
    onChange(next.value);
    requestAnimationFrame(() => Array.from(group.current?.querySelectorAll<HTMLInputElement>('input[type="radio"]') ?? []).find((r) => r.value === next.value)?.focus());
  };

  return (
    <>
      <PickButton refEl={button} id={buttonId} label={label} labelledBy={labelledBy} expanded={overlay.open} controls={groupId} popup="dialog"
        icon="volume" value={current?.label ?? ''} disabled={disabled} size={size}
        onToggle={() => (overlay.open ? overlay.close(true) : overlay.show())} onKeyDown={(e) => { if (opensOn(e) && !overlay.open) { e.preventDefault(); overlay.show(); } }} />
      <Overlay open={overlay.open} mode={overlay.mode} onClose={overlay.close} anchor={button} title={label} trap dialog initialFocus={checked}
        foot={<button type="button" className="btn primary sm" onClick={() => overlay.close(true)}>{t('common.done')}</button>}>
        <div ref={group} id={groupId} className="snd" role="radiogroup" aria-label={label} onKeyDown={onGroupKey}>
          {options.map((o) => (
            <div key={o.value} className="snd-row">
              <label>
                <input ref={o.value === value ? checked : undefined} type="radio" className="radio" name={groupId} value={o.value}
                  checked={o.value === value} disabled={o.disabled} onChange={() => onChange(o.value)} />
                {o.label}
              </label>
              <button type="button" className="icon-btn" aria-pressed={playing === o.value} aria-label={`${o.label} ${t('tone.preview')}`} onClick={() => play(o.value)}>
                <Icon name="play" size={18} className="play-ic" />
                <span className="eq" aria-hidden="true"><i /><i /><i /></span>
              </button>
            </div>
          ))}
        </div>
      </Overlay>
    </>
  );
}
