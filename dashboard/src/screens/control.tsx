import { useState } from 'preact/hooks';
import { Icon } from '../lib/icons.tsx';
import { Btn, Card, Load, Select } from '../lib/ui.tsx';
import { t } from '../lib/store.ts';
import { act, api, list, useApi } from '../lib/api.ts';

/** What JARVIS may control. Used as a step of the setup and later under Security. */
export function Control({ done }: { done?: () => void }) {
  const r = useApi('/api/control', ['policy.changed']), [own, setOwn] = useState(!done), [busy, setBusy] = useState(false);
  const put = async (area: string, level: string): Promise<void> => { setBusy(true); await act(() => api.put('/api/control', { area, level })); await r.reload(); setBusy(false); };
  const all = async (level: string): Promise<void> => { await put('*', level); done?.(); };
  const rows = <Load of={r} lines={8}>{(d: any) => <div class="items">{list(d.areas).map((a: any) => <div class="item" key={a.id}><Icon n={a.icon} s={20} /><span class="grow"><b>{t(a.nl, a.en)}</b><span class="meta"><span>{t(a.nlInfo, a.enInfo)}</span></span></span><span style={{ width: '150px' }}><Select label={t(a.nl, a.en)} value={a.level} onChange={(v) => void put(a.id, v)} options={[['off', t('Uit', 'Off')], ['ask', t('Eerst vragen', 'Ask first')], ...(a.canOn ? [['on', t('Aan', 'On')] as [string, string]] : [])]} /></span></div>)}</div>}</Load>;
  const note = <p class="muted">{t('Gevaarlijke acties, zoals iets wissen of een programma installeren, vraagt JARVIS altijd eerst.', 'JARVIS always asks first before dangerous actions, such as deleting something or installing a program.')}</p>;
  if (!done) return <Card title={t('Wat JARVIS mag bedienen', 'What JARVIS may control')} icon="shield">{note}<div class="row wrap"><Btn small disabled={busy} onClick={() => void all('on')}>{t('Alles aan', 'All on')}</Btn><Btn small disabled={busy} onClick={() => void all('ask')}>{t('Alles eerst vragen', 'Always ask first')}</Btn><Btn small disabled={busy} onClick={() => void all('off')}>{t('Alles uit', 'All off')}</Btn></div>{rows}</Card>;
  return <div class="gate"><div class="box control-step"><h1>{t('Wat mag JARVIS bedienen?', 'What may JARVIS control?')}</h1><p>{t('Je kunt dit later aanpassen bij Beveiliging.', 'You can change this later under Security.')}</p>
    {own ? <>{rows}{note}<Btn kind="primary" disabled={busy} onClick={done}>{t('Klaar', 'Done')}</Btn></> : <><Btn kind="primary" icon="monitor" disabled={busy} onClick={() => void all('on')}>{t('Alles bedienen', 'Control everything')}</Btn><Btn icon="shield" disabled={busy} onClick={() => void all('ask')}>{t('Alles, maar eerst vragen', 'Everything, but ask first')}</Btn><Btn icon="settings" disabled={busy} onClick={() => setOwn(true)}>{t('Zelf kiezen', 'Choose myself')}</Btn><Btn icon="chat" disabled={busy} onClick={() => void all('off')}>{t('Alleen praten', 'Only talk')}</Btn>{note}</>}</div></div>;
}
