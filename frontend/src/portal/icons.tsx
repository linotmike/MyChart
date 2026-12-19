const paths = {
  home: 'M3 11.5 12 4l9 7.5M5.5 9.5V20h5v-6h3v6h5V9.5',
  messages: 'M3.5 6h17v12h-17zM3.5 6.5l8.5 6.5 8.5-6.5',
  visits: 'M4 6h16v14H4zM4 10h16M8 3.5v4M16 3.5v4M8 14h3v3H8z',
  results: 'M9 3.5h6M10 3.5v6L5 19a1.5 1.5 0 0 0 1.3 2h11.4a1.5 1.5 0 0 0 1.3-2l-5-9.5v-6M7.5 15h9',
  medications: 'M8.6 3.9a4 4 0 0 1 5.6 0l5.9 5.9a4 4 0 0 1-5.6 5.6L8.6 9.5a4 4 0 0 1 0-5.6zM11.4 6.7l5.9 5.9M5 13.5l5.5 5.5M3.5 16a3 3 0 0 0 4.5 4',
  billing: 'M3.5 6.5h17v11h-17zM3.5 10h17M7 14.5h4',
  health: 'M12 20s-7.5-4.6-7.5-10A4.3 4.3 0 0 1 12 7.4 4.3 4.3 0 0 1 19.5 10c0 5.4-7.5 10-7.5 10zM8 12h2.5l1-2 2 4 1-2H16',
  profile: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4.5 20.5a7.5 7.5 0 0 1 15 0',
  shield: 'M12 3.5 5 6v5.5c0 4.5 3 7.8 7 9 4-1.2 7-4.5 7-9V6zM9 12l2 2 4-4',
  menu: 'M4 7h16M4 12h16M4 17h16',
  close: 'M6 6l12 12M18 6 6 18',
  chevron: 'M9 6l6 6-6 6',
  back: 'M15 6l-6 6 6 6',
  bell: 'M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5h4',
  check: 'M5 12.5l4.5 4.5L19 7.5',
  plus: 'M12 5v14M5 12h14',
  signout: 'M14 4.5H5.5v15H14M10 12h10M16.5 8.5 20 12l-3.5 3.5',
  search: 'M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13zM15.5 15.5 20 20',
  clock: 'M12 20.5a8.5 8.5 0 1 0 0-17 8.5 8.5 0 0 0 0 17zM12 7.5V12l3 2',
  users: 'M9 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7zM2.5 20a6.5 6.5 0 0 1 13 0M16 4.3a3.5 3.5 0 0 1 0 6.4M18 14a6.5 6.5 0 0 1 3.5 6',
  clipboard: 'M8.5 4.5h-2v16h11v-16h-2M8.5 3.5h7v3h-7zM9 11h6M9 15h4',
  today: 'M4 6h16v14H4zM4 10h16M8 3.5v4M16 3.5v4M12 13v3l2 1',
  share: 'M17 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM7 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM17 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM9.6 13.5l4.8 3M14.4 6.5l-4.8 3',
} as const;

export type IconName = keyof typeof paths;

export function Icon({ name, size = 22 }: { name: IconName; size?: number }) {
  return <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"
    strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false"><path d={paths[name]} /></svg>;
}

/** The MyChart Ethiopia mark: a chart line inside a rounded shield, in the brand's own colours. */
export function Logo({ size = 34 }: { size?: number }) {
  return <svg width={size} height={size} viewBox="0 0 40 40" aria-hidden="true" focusable="false">
    <rect x="2" y="2" width="36" height="36" rx="10" fill="#ffffff" />
    <path d="M9 22h6l3-8 4 14 3-6h6" fill="none" stroke="#0b5d63" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" />
    <circle cx="31" cy="11" r="3.2" fill="#f2a900" />
  </svg>;
}
