/** Prints one card (a receipt or a queue ticket) on its own, instead of the whole screen. */
export function printOnly(element: HTMLElement | null) {
  if (!element) { window.print(); return; }
  element.classList.add('print-me');
  document.body.classList.add('print-one');
  const done = () => {
    element.classList.remove('print-me');
    document.body.classList.remove('print-one');
    window.removeEventListener('afterprint', done);
  };
  window.addEventListener('afterprint', done);
  window.print();
  // Some browsers print synchronously and never fire afterprint.
  window.setTimeout(done, 1000);
}
