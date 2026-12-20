import { language, setLanguage } from './index';

/** Switches between English and Amharic. Each option is labeled in its own language. */
export function LanguageSwitch({ className = '' }: { className?: string }) {
  const next = language() === 'am' ? 'en' : 'am';
  return <button type="button" className={`language-switch ${className}`} lang={next}
    aria-label={next === 'am' ? 'Switch to Amharic' : 'ወደ እንግሊዝኛ ቀይር'} onClick={() => setLanguage(next)}>
    {next === 'am' ? 'አማርኛ' : 'English'}
  </button>;
}
