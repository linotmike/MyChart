import { useEffect, useState } from 'react';
import { QueueEntry, departmentLabel, queueApi } from '../api';
import { EmptyCard, Loading, PageTitle, errorText, time } from './PatientPortal';
import { t } from '../i18n';

type Room = { facilityId: string; facilityName: string; entries: QueueEntry[] };
const minutes = (iso: string) => Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60000));

/**
 * The doctor's side of the walk-in queue: everyone waiting today where they work. "Call next" takes the first
 * patient who asked for them or for any doctor, gives them the record and opens the chart.
 */
export function WaitingRoom({ myId, openChart, notify }: { myId: string | null; openChart: (id: string) => void; notify: (text: string) => void }) {
  const [rooms, setRooms] = useState<Room[] | null>(null);
  const [version, setVersion] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    const load = () => queueApi.rooms(controller.signal).then(setRooms)
      .catch((failure: unknown) => { if (!controller.signal.aborted) setError(errorText(failure)); });
    void load();
    const timer = window.setInterval(() => void load(), 20000);
    return () => { controller.abort(); window.clearInterval(timer); };
  }, [version]);
  const run = async (work: () => Promise<unknown>, done: string) => {
    setBusy(true); setError('');
    try { await work(); notify(done); setVersion((v) => v + 1); } catch (failure) { setError(errorText(failure)); } finally { setBusy(false); }
  };
  const callAndOpen = async (work: () => Promise<QueueEntry>) => {
    setBusy(true); setError('');
    try {
      const entry = await work();
      notify(t('Number {0}, {1}, is with you.', { 0: String(entry.number), 1: String(entry.patientName) }));
      openChart(entry.patientId);
    } catch (failure) { setError(errorText(failure)); setVersion((v) => v + 1); } finally { setBusy(false); }
  };

  return <div data-testid="waiting-room">
    <PageTitle back={false} title={t('Waiting room')} icon="users" />
    {error && <div className="banner error" role="alert">{error}</div>}
    {rooms === null ? (!error && <Loading />) : rooms.length === 0
      ? <EmptyCard icon="users" title={t('No hospital or clinic yet')} text={t('Once a hospital adds you as one of its doctors, its waiting room appears here.')} />
      : rooms.map((room) => {
        const waiting = room.entries.filter((e) => e.status === 'WAITING');
        const mine = room.entries.filter((e) => e.status === 'WITH_DOCTOR' && e.doctorId === myId);
        const forMe = waiting.filter((e) => !e.requestedDoctorId || e.requestedDoctorId === myId);
        return <section key={room.facilityId} className="card" data-testid="waiting-room-facility">
          <h2>{room.facilityName}</h2>
          <div className="queue-stats">
            <div><span className="queue-stat">{waiting.length}</span><span className="muted">{t('waiting')}</span></div>
            <div><span className="queue-stat">{forMe.length}</span><span className="muted">{t('for you or anyone')}</span></div>
            <div><span className="queue-stat">{room.entries.filter((e) => e.status === 'DONE').length}</span><span className="muted">{t('seen today')}</span></div>
          </div>
          {mine.length > 0 && <><h3>{t('With you')}</h3><ul className="rows">{mine.map((e) => <li key={e.id} data-testid="with-me">
            <span className="queue-badge">{e.number}</span>
            <span><strong>{e.patientName}</strong><span className="muted">{t(String(departmentLabel(e.department)))}{e.reason ? ` · ${e.reason}` : ''}
              {e.calledAt ? ` · ${t('since {0}', { 0: String(time(e.calledAt)) })}` : ''}</span></span>
            <span className="row-end member-actions">
              <button className="button small" disabled={busy} onClick={() => openChart(e.patientId)}>{t('Open chart')}</button>
              <button className="button small" disabled={busy} onClick={() => void run(() => queueApi.back(e.id), t('{0} is back in the queue.', { 0: String(e.patientName) }))}>{t('Back to queue')}</button>
              <button className="button small primary" disabled={busy} onClick={() => void run(() => queueApi.done(e.id), t('Finished with {0}.', { 0: String(e.patientName) }))}>{t('Done')}</button>
            </span></li>)}</ul></>}
          <div className="actions">
            <button className="button primary" disabled={busy || forMe.length === 0}
              onClick={() => void callAndOpen(() => queueApi.callNext(room.facilityId))}>
              {forMe.length ? t('Call next: number {0}', { 0: String(forMe[0].number) }) : t('Nobody waiting for you')}</button>
          </div>
          {waiting.length > 0 && <><h3>{t('Waiting')}</h3><ul className="rows">{waiting.map((e) => <li key={e.id} data-testid="waiting-row">
            <span className="queue-badge">{e.number}</span>
            <span><strong>{e.patientName}</strong>
              <span className="muted">{t(String(departmentLabel(e.department)))} · {e.requestedDoctor ?? t('Any doctor')}{e.reason ? ` · ${e.reason}` : ''}
                {` · ${t('waiting {0} min', { 0: String(minutes(e.checkedInAt)) })}`}{e.appointmentAt ? ` · ${t('booked {0}', { 0: String(time(e.appointmentAt)) })}` : ''}</span></span>
            <span className="row-end"><button className="button small" disabled={busy}
              onClick={() => void callAndOpen(() => queueApi.call(e.id))}>{t('Call in')}</button></span></li>)}</ul></>}
        </section>;
      })}
  </div>;
}
