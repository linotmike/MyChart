import { t } from '../i18n';

/** Marks an entry that came from a connected facility's own record system. */
export function SourceTag({ source }: { source?: string | null }) {
  if (!source) return null;
  return <span className="source-tag" title={t('Sent by {name} from its own record system', { name: source })}>{t('From {name}', { name: source })}</span>;
}
