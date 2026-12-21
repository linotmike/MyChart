import React, { useEffect, useState } from 'react';
import ReactDOM from 'react-dom/client';
import { Onboarding } from './Onboarding';
import { LANGUAGE_EVENT, language } from './i18n';
import './styles.css';

/** Redraws the app when the language changes. */
function App() {
  const [lang, setLang] = useState(language());
  useEffect(() => {
    document.documentElement.lang = lang;
    const changed = () => setLang(language());
    window.addEventListener(LANGUAGE_EVENT, changed);
    return () => window.removeEventListener(LANGUAGE_EVENT, changed);
  }, [lang]);
  return <Onboarding key={lang} />;
}

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
