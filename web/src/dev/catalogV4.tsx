/**
 * The web v4 component catalogue (web v4 plan 2.2, V1; development only, /v4-catalog.html in the dev server, never built): every
 * B2 component by state (default, hover, focus, pressed, disabled, error, loading), light and dark side by side — the frame
 * page shows two frames of itself (`?frame=1&scheme=light|dark`). `?lang=en|ja` switches the language, a narrow window (under
 * 600 px, or one frame opened alone) shows the pickers as bottom sheets. Sample values here are not product copy.
 */
import { StrictMode, useState, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import '../v4/v4.css'; // B2 and the v4 isolation (the old stylesheets come in with ?legacy=1, e2e/v4/isolation.spec.ts)
import './catalogV4.css';
import {
  AlertDialog, Avatar, Bands, Banner, Button, Checkbox, DatePicker, DayPicker, Dialog, Field, IconButton, ICON_NAMES, Icon, Input, Kbd, LimitRing,
  List, ListItem, Logo, Menu, Orb, Radio, Segmented, Select, Skeleton, Slider, SoundPicker, StateBlock, Status, Switch, Tabs, tabPanelProps, Textarea,
  TextField, TimeField, ToastRegion, useGlassIdle, useToasts, ZoneCombobox, GROUP_COLORS, type BandItem,
} from '../ds';
import { I18nProvider, useI18n } from '../i18n/I18nProvider';
import type { Lang } from '../i18n/strings';

const q = new URLSearchParams(location.search);
const LANG = (q.get('lang') ?? 'ko') as Lang;

function Frames() {
  const pass = (scheme: string) => `/v4-catalog.html?frame=1&scheme=${scheme}&lang=${LANG}${location.hash}`;
  return (
    <div className="cat-frames">
      <iframe title="light" src={pass('light')} />
      <iframe title="dark" src={pass('dark')} />
    </div>
  );
}

const Spec = ({ cap, children, wide }: { cap: string; children: ReactNode; wide?: boolean }) => (
  <div className={wide ? 'cat-st wide' : 'cat-st'}><span className="cat-cap">{cap}</span><div className="cat-row">{children}</div></div>
);
const Section = ({ id, title, children }: { id: string; title: string; children: ReactNode }) => (
  <section id={id} className="panel cat-sec" aria-labelledby={`${id}-h`}><h2 id={`${id}-h`}>{title}</h2><div className="cat-grid">{children}</div></section>
);
const STATES = [['default', ''], ['hover', 'is-hover'], ['focus', 'is-focus'], ['pressed', 'is-active']] as const;

function Catalogue() {
  const { t } = useI18n();
  useGlassIdle();
  const [sel, setSel] = useState('g1');
  const [zone, setZone] = useState('Asia/Seoul');
  const [sound, setSound] = useState('bell');
  const [date, setDate] = useState('2026-12-12');
  const [time24, setTime24] = useState('06:30');
  const [time12, setTime12] = useState('18:45');
  const [snooze, setSnooze] = useState(5);
  const [seg, setSeg] = useState<'list' | 'week'>('list');
  const [tab, setTab] = useState<'g1' | 'g2' | 'g3'>('g1');
  const [tab2, setTab2] = useState<'now' | 'members' | 'alarms'>('now');
  const [days, setDays] = useState([1, 2, 3, 4, 5]);
  const [on, setOn] = useState(true);
  const [check, setCheck] = useState(true);
  const [radio, setRadio] = useState('24');
  const [dialog, setDialog] = useState(false);
  const [alert, setAlert] = useState(false);
  const [withPickers, setWithPickers] = useState(false);
  const [band, setBand] = useState(true);
  const toasts = useToasts();
  const groupOptions = [
    { value: 'me', label: '개인' }, { value: 'g1', label: '우리집' }, { value: 'g2', label: '새벽 러닝', sub: '3' }, { value: 'g3', label: '7시 스터디' },
    { value: 'g4', label: '가족 여행', disabled: true },
  ];
  const zones = [
    { value: 'Asia/Seoul', label: '서울', sub: 'UTC+9', keywords: 'seoul korea' }, { value: 'Asia/Tokyo', label: '도쿄', sub: 'UTC+9', keywords: 'tokyo japan' },
    { value: 'Europe/London', label: '런던', sub: 'UTC+0', keywords: 'london uk' }, { value: 'America/New_York', label: '뉴욕', sub: 'UTC−5', keywords: 'new york usa' },
    { value: 'Asia/Kolkata', label: '뉴델리', sub: 'UTC+5:30', keywords: 'new delhi india kolkata' },
    { value: 'Asia/Shanghai', label: '상하이', sub: 'UTC+8', keywords: 'shanghai china' }, { value: 'Asia/Singapore', label: '싱가포르', sub: 'UTC+8', keywords: 'singapore' },
    { value: 'Asia/Bangkok', label: '방콕', sub: 'UTC+7', keywords: 'bangkok' }, { value: 'Asia/Dubai', label: '두바이', sub: 'UTC+4', keywords: 'dubai' },
    { value: 'Europe/Moscow', label: '모스크바', sub: 'UTC+3', keywords: 'moscow' }, { value: 'Europe/Berlin', label: '베를린', sub: 'UTC+1', keywords: 'berlin germany' },
    { value: 'Europe/Paris', label: '파리', sub: 'UTC+1', keywords: 'paris france' }, { value: 'America/Sao_Paulo', label: '상파울루', sub: 'UTC−3', keywords: 'sao paulo brazil' },
    { value: 'America/Chicago', label: '시카고', sub: 'UTC−6', keywords: 'chicago' }, { value: 'America/Los_Angeles', label: '로스앤젤레스', sub: 'UTC−8', keywords: 'los angeles' },
    { value: 'Pacific/Honolulu', label: '호놀룰루', sub: 'UTC−10', keywords: 'honolulu hawaii' }, { value: 'Australia/Sydney', label: '시드니', sub: 'UTC+11', keywords: 'sydney australia' },
  ];
  const sounds = [{ value: 'bell', label: '맑은 종' }, { value: 'dawn', label: '새벽' }, { value: 'chime', label: '차임' }];
  const bandItems: BandItem[] = band ? [{ id: 'missed', tone: 'aux', icon: 'bell', text: '놓친 알람 1개' }] : [];

  return (
    <main className="cat">
      <div className="sky" aria-hidden="true" />
      <header className="cat-head"><Logo size={28} /><h1>Larmu B2 components</h1></header>

      <Section id="buttons" title="Buttons">
        {(['primary', 'secondary', 'text', 'danger'] as const).map((v) => (
          <Spec key={v} cap={v} wide>
            {STATES.map(([n, cls]) => <Button key={n} variant={v} className={cls || undefined}>{n}</Button>)}
            <Button variant={v} disabled>disabled</Button>
            <Button variant={v} loading>loading</Button>
          </Spec>
        ))}
        <Spec cap="sizes"><Button size="sm">sm 36</Button><Button>44</Button><Button size="lg" variant="primary">lg 48</Button></Spec>
        <Spec cap="icon buttons">
          <IconButton icon="sun" label={t('common.close')} />
          <IconButton icon="sun" label="hover" className="is-hover" />
          <IconButton icon="sun" label="focus" className="is-focus" />
          <IconButton icon="bell" label="pressed" pressed />
          <IconButton icon="trash" label="disabled" disabled />
        </Spec>
        <Spec cap="link (in text)"><p>Read the <a className="link" href="#buttons">privacy policy</a>, <a className="link is-hover" href="#buttons">hover</a> and <a className="link is-focus" href="#buttons">focus</a>.</p></Spec>
      </Section>

      <Section id="fields" title="Fields">
        <Spec cap="default" wide><TextField label={t('cf.f.time')} placeholder="06:30" /></Spec>
        <Spec cap="hover, focus"><Input className="is-hover" defaultValue="hover" aria-label="hover" /><Input className="is-focus" defaultValue="focus" aria-label="focus" /></Spec>
        <Spec cap="error" wide><TextField label="Name" defaultValue="" error="Write a name" help="Up to 40 characters" /></Spec>
        <Spec cap="disabled"><Input disabled defaultValue="disabled" aria-label="disabled" /></Spec>
        <Spec cap="textarea" wide><Field label="Note">{(ids) => <Textarea id={ids.id} aria-describedby={ids.describedBy} defaultValue="Two lines of text" />}</Field></Spec>
      </Section>

      <Section id="choice" title="Switch, checkbox, radio">
        <Spec cap="switch"><Switch checked={on} onChange={setOn} label="on" /><Switch checked={false} onChange={() => {}} label="off" /><Switch checked onChange={() => {}} label="disabled" disabled /></Spec>
        <Spec cap="checkbox" wide>
          <Checkbox checked={check} onChange={setCheck}>Checked</Checkbox><Checkbox checked={false} onChange={() => {}}>Off</Checkbox>
          <Checkbox checked={false} indeterminate onChange={() => {}}>Some</Checkbox><Checkbox checked={false} invalid onChange={() => {}}>Error</Checkbox>
          <Checkbox checked disabled onChange={() => {}}>Disabled</Checkbox>
        </Spec>
        <Spec cap="radio"><Radio name="hc" value="24" checked={radio === '24'} onChange={setRadio}>24</Radio><Radio name="hc" value="12" checked={radio === '12'} onChange={setRadio}>12</Radio></Spec>
      </Section>

      <Section id="choose" title="Segments, tabs, days">
        <Spec cap="segmented"><Segmented label="View" value={seg} onChange={setSeg} options={[{ value: 'list', label: 'List', icon: 'list' }, { value: 'week', label: 'Week', icon: 'week' }]} /></Spec>
        <Spec cap="tabs" wide>
          <Tabs id="cat-tabs" label="Groups" value={tab} onChange={setTab} tabs={[{ value: 'g1', label: '우리집', lead: <Orb color={0} groupId="g1" /> }, { value: 'g2', label: '새벽 러닝', lead: <Orb color={2} groupId="g2" /> }, { value: 'g3', label: '7시 스터디', lead: <Orb color={1} groupId="g3" /> }]} />
          <div {...tabPanelProps('cat-tabs', tab)} className="vh">{tab}</div>
        </Spec>
        <Spec cap="tabs, underlined" wide>
          <Tabs id="cat-tabs2" label="Group" underline value={tab2} onChange={setTab2} tabs={[{ value: 'now', label: 'Now' }, { value: 'members', label: 'Members' }, { value: 'alarms', label: 'Alarms' }]} />
          <div {...tabPanelProps('cat-tabs2', tab2)} className="vh">{tab2}</div>
        </Spec>
        <Spec cap="days" wide><DayPicker label="Days" value={days} onChange={setDays} lang={LANG} /></Spec>
      </Section>

      <Section id="pickers" title="Pickers (popover from 600 px, bottom sheet under)">
        <Spec cap="select" wide><Select label={t('filter.group')} value={sel} onChange={setSel} options={groupOptions} icon="users" /></Spec>
        <Spec cap="select: invalid, disabled" wide><Select label="invalid" value="g1" onChange={() => {}} options={groupOptions} invalid /><Select label="disabled" value="g1" onChange={() => {}} options={groupOptions} disabled /></Spec>
        <Spec cap="time zone" wide><ZoneCombobox label={t('tz.title')} value={zone} onChange={setZone} options={zones} searchLabel={t('app.tz.search')} emptyText={t('app.tz.none')} /></Spec>
        <Spec cap="sound" wide><SoundPicker label={t('sound.sound')} value={sound} onChange={setSound} options={sounds} preview={async () => true} stop={() => {}} /></Spec>
        <Spec cap="date" wide><DatePicker label="Date" value={date} onChange={setDate} min="2026-12-10" today="2026-12-10" /></Spec>
        <Spec cap="menu"><Menu label="More" items={[{ label: 'Edit', icon: 'edit', onSelect: () => toasts.show('Edit') }, { label: 'Copy link', icon: 'link', onSelect: () => toasts.show('Copied') }, { label: 'Leave group', icon: 'logout', danger: true, separated: true, onSelect: () => setAlert(true) }]} /></Spec>
      </Section>

      <Section id="time" title="Time, slider">
        <Spec cap="24-hour" wide><TimeField label={t('cf.f.time')} value={time24} onChange={setTime24} id="t24" /></Spec>
        <Spec cap="12-hour" wide><TimeField label={t('cf.f.time')} value={time12} onChange={setTime12} h12 id="t12" /></Spec>
        <Spec cap="small" wide><TimeField label={t('cf.f.time')} value={time24} onChange={setTime24} small id="tsm" /></Spec>
        <Spec cap="slider" wide><Slider label="Snooze" value={snooze} min={1} max={30} onChange={setSnooze} format={(n) => `${n} min`} id="sl" /></Spec>
      </Section>

      <Section id="feedback" title="Dialogs, toasts, bands, banners">
        <Spec cap="dialog"><Button onClick={() => setDialog(true)}>Open dialog</Button><Button variant="danger" onClick={() => setAlert(true)}>Alert dialog</Button>
          <Button onClick={() => setWithPickers(true)}>Dialog with pickers</Button></Spec>
        <Spec cap="toast"><Button onClick={() => toasts.show('Deleted', { label: t('snack.undo'), run: () => toasts.show('Restored') })}>Show toast</Button></Spec>
        <Spec cap="band" wide><Button size="sm" onClick={() => setBand((b) => !b)}>Toggle band</Button><div className="cat-full"><Bands items={bandItems} /></div></Spec>
        <Spec cap="banners" wide>
          <div className="cat-full"><Banner tone="req" icon="alert" action={<Button size="sm">Fix</Button>}>Allow notifications to ring here</Banner></div>
          <div className="cat-full"><Banner tone="aux" icon="info">Rings while this tab is open</Banner></div>
        </Spec>
      </Section>

      <Section id="states" title="Loading, empty, error, status">
        <Spec cap="skeleton" wide><div className="cat-full cat-stack"><Skeleton width="40%" height={12} /><Skeleton width="70%" height={40} /><Skeleton width="55%" /></div></Spec>
        <Spec cap="empty" wide><StateBlock kind="empty" icon="bell" title="No alarms yet" body="Add the first one" action={<Button variant="primary" icon="plus">Add</Button>} /></Spec>
        <Spec cap="error" wide><StateBlock kind="error" title="Couldn’t load" body="Check the connection" onRetry={() => {}} /></Spec>
        <Spec cap="loading" wide><StateBlock kind="loading" /></Spec>
        <Spec cap="status" wide>{(['ok', 'warn', 'danger', 'info', 'off'] as const).map((tone) => <Status key={tone} tone={tone}>{tone}</Status>)}</Spec>
      </Section>

      <Section id="identity" title="Groups, people, limits, lists">
        <Spec cap="group colours 0–5 (U8: 3–5 waiting for a look)" wide>
          {GROUP_COLORS.map((c, i) => <span key={c} className="cat-orb"><Orb color={i} groupId="" size="big" /><Avatar name={c} color={i} groupId="" /><span>{i} {c}</span></span>)}
          <span className="cat-orb"><Orb personal size="big" /><Avatar name="Me" me /><span>personal</span></span>
        </Spec>
        <Spec cap="limit rings"><LimitRing used={2} max={3} label="Alarm devices" /><LimitRing used={3} max={3} label="Web sign-ins" /></Spec>
        <Spec cap="keys"><Kbd>Ctrl</Kbd><Kbd>K</Kbd><Kbd>?</Kbd></Spec>
        <Spec cap="list" wide>
          <div className="cat-full">
            <List label="Members">
              <ListItem lead={<Avatar name="박지민" color={0} groupId="g1" />} title="박지민" sub="Joined 10 Oct" end="Owner" />
              <ListItem lead={<Avatar name="정하늘" color={2} groupId="g2" />} title="정하늘" sub="Joined 2 Nov" end={<Switch checked onChange={() => {}} label="Share" />} selected />
              <ListItem lead={<span className="li-ic"><Icon name="browser" /></span>} title="Chrome on Linux" sub="This browser" end={<Status tone="ok">Rings</Status>} off />
            </List>
          </div>
        </Spec>
        <Spec cap="icons" wide>{ICON_NAMES.map((n) => <span key={n} title={n}><Icon name={n} /></span>)}</Spec>
      </Section>

      <Dialog open={dialog} onClose={() => setDialog(false)} title="Change the time zone?" description="Alarms keep their local time." actions={<><Button onClick={() => setDialog(false)}>{t('common.cancel')}</Button><Button variant="primary" onClick={() => setDialog(false)}>{t('common.ok')}</Button></>} />
      <AlertDialog open={alert} title="Leave this group?" description="Its alarms stop on your devices." cancelLabel={t('common.cancel')} confirmLabel="Leave" danger onConfirm={() => setAlert(false)} onCancel={() => setAlert(false)} />
      {/* Pickers inside a modal dialog: their list or sheet opens inside the dialog's layer (ds/Overlay.tsx popRoot). */}
      <Dialog open={withPickers} onClose={() => setWithPickers(false)} title="Move the alarm" actions={<Button variant="primary" onClick={() => setWithPickers(false)}>{t('common.ok')}</Button>}>
        <div className="cat-stack">
          <Select label="Group in dialog" value={sel} onChange={setSel} options={groupOptions} />
          <DatePicker label="Date in dialog" value={date} onChange={setDate} min="2026-12-10" today="2026-12-10" />
        </div>
      </Dialog>
      <ToastRegion items={toasts.items} onDismiss={toasts.dismiss} />
    </main>
  );
}

if (q.has('legacy')) await import('../theme/legacy.css');
if (q.has('frame') || innerWidth < 900) {
  const scheme = q.get('scheme');
  if (scheme === 'light' || scheme === 'dark') document.documentElement.dataset.scheme = scheme;
  if (q.has('reduce')) document.documentElement.classList.add('reduce-motion');
  document.documentElement.lang = LANG;
  createRoot(document.getElementById('root')!).render(<StrictMode><I18nProvider lang={LANG}><Catalogue /></I18nProvider></StrictMode>);
} else {
  createRoot(document.getElementById('root')!).render(<Frames />);
}
