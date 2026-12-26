import { useEffect, useMemo, useState } from 'react';
import { dateLocale, t } from '../i18n';
import { TimelineData, TimelineEntry, TimelineKind, portalApi } from './portalApi';
import { EmptyCard, Loading, PageTitle, shortDate, time } from './PatientPortal';
import { SourceTag } from './SourceTag';

// One list of everything on a patient's record, from MyChart and from every connected facility.

const KINDS: { id: TimelineKind; label: string }[] = [
  { id: 'HEALTH_ISSUE', label: 'Health issue' }, { id: 'ALLERGY', label: 'Allergy' }, { id: 'MEDICATION', label: 'Medication' },
  { id: 'RESULT', label: 'Test result' }, { id: 'VISIT', label: 'Visit' }, { id: 'APPOINTMENT', label: 'Appointment' },
];
const kindLabel = (kind: TimelineKind) => KINDS.find((k) => k.id === kind)?.label ?? kind;

const STATUS: Record<string, { label: string; tone: string }> = {
  RESOLVED: { label: 'Resolved', tone: 'ok' }, STOPPED: { label: 'Stopped', tone: '' }, CANCELLED: { label: 'Canceled', tone: '' },
  NO_SHOW: { label: 'Missed', tone: 'warn' }, COMPLETED: { label: 'Completed', tone: 'ok' }, PRELIMINARY: { label: 'Preliminary', tone: 'warn' },
  NOT_RELEASED: { label: 'Not yet released', tone: 'warn' }, SEVERE: { label: 'Severe', tone: 'danger' },
  MODERATE: { label: 'Moderate', tone: 'warn' }, MILD: { label: 'Mild', tone: '' }, SCHEDULED: { label: 'Scheduled', tone: 'ok' },
};

const monthOf = (iso: string) => new Intl.DateTimeFormat(dateLocale(), { month: 'long', year: 'numeric', timeZone: 'Africa/Addis_Ababa' })
  .format(new Date(iso));

function Row({ entry }: { entry: TimelineEntry }) {
  const status = STATUS[entry.status];
  return <li data-testid="timeline-entry">
    <span className="timeline-when">{entry.at ? shortDate(entry.at) : t('Date not known')}
      {entry.at && !entry.dateOnly && <span className="muted">{time(entry.at)}</span>}</span>
    <span className="grow"><span className="timeline-kind">{t(kindLabel(entry.kind))}</span>
      <strong>{entry.title ?? t(kindLabel(entry.kind))}</strong><SourceTag source={entry.source} />
      {entry.detail && <span className="muted">{entry.detail}</span>}</span>
    {status && <span className={`badge ${status.tone}`}>{t(status.label)}</span>}
  </li>;
}

/** The whole record in date order. {@code title} is shown on the patient side; the clinic chart passes none. */
export function Timeline({ patientId, title = 'Timeline' }: { patientId: string; title?: string | null }) {
  const [data, setData] = useState<TimelineData | null>(null);
  const [error, setError] = useState('');
  const [kind, setKind] = useState<TimelineKind | ''>('');
  useEffect(() => {
    const controller = new AbortController();
    portalApi.timeline(patientId, controller.signal).then(setData)
      .catch(() => { if (!controller.signal.aborted) setError(t('Your timeline could not be loaded. Try again in a moment.')); });
    return () => controller.abort();
  }, [patientId]);

  const groups = useMemo(() => {
    const shown = (data?.entries ?? []).filter((e) => !kind || e.kind === kind);
    const out: { label: string; entries: TimelineEntry[] }[] = [];
    for (const entry of shown) {
      const label = entry.at ? monthOf(entry.at) : t('Date not known');
      if (out.length === 0 || out[out.length - 1].label !== label) out.push({ label, entries: [] });
      out[out.length - 1].entries.push(entry);
    }
    return out;
  }, [data, kind]);

  return <div className="timeline">
    {title && <PageTitle title={title} icon="health" />}
    <p className="muted" data-testid="timeline-scope">{t('This shows records entered in MyChart and records sent by facilities connected to MyChart. Care at other places does not appear here.')}</p>
    {error && <div className="banner error" role="alert">{error}</div>}
    {!data ? (!error && <Loading />) : <>
      {data.sources.length > 0 && <section className="card" data-testid="timeline-sources"><h2>{t('Where your records come from')}</h2>
        <ul className="rows">{data.sources.map((s) => <li key={s.facilityId}><span><strong>{s.name}</strong>
          <span className="muted">{s.lastReceivedAt ? t('Last sent records {date}', { date: `${shortDate(s.lastReceivedAt)} ${time(s.lastReceivedAt)}` })
            : t('No records received yet')}</span></span>
          {!s.connected && <span className="badge">{t('No longer connected')}</span>}</li>)}</ul></section>}
      {data.upcoming.length > 0 && <section className="card"><h2>{t('Coming up')}</h2>
        <ul className="rows timeline-rows">{data.upcoming.map((e) => <Row key={`${e.kind}-${e.id}`} entry={e} />)}</ul></section>}
      <div className="form inline-form">
        <label htmlFor="timeline-kind">{t('Show')}</label>
        <select id="timeline-kind" value={kind} onChange={(event) => setKind(event.target.value as TimelineKind | '')}>
          <option value="">{t('All records')}</option>
          {KINDS.map((k) => <option key={k.id} value={k.id}>{t(k.label)}</option>)}</select>
      </div>
      {groups.length === 0 ? <EmptyCard icon="health" title={t('Nothing to show')} text={t('Nothing on your record yet.')} />
        : <div data-testid="timeline-history">{groups.map((group) => <section className="card" key={group.label}><h2>{group.label}</h2>
          <ul className="rows timeline-rows">{group.entries.map((e) => <Row key={`${e.kind}-${e.id}`} entry={e} />)}</ul></section>)}</div>}
    </>}
  </div>;
}
