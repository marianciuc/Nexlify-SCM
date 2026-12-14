/**
 * After a failed submit: brings the first invalid field or the operation error of the open dialog into view and focuses it.
 * The body of a dialog scrolls, so a message above or below the visible part would otherwise go unnoticed.
 */
export function revealFirstProblem(): void {
  window.requestAnimationFrame(() => {
    const target = document.querySelector<HTMLElement>('[data-slot=form-dialog] [aria-invalid="true"], [data-slot=form-dialog] [role=alert]');
    if (!target) return;
    if (!target.matches('input, textarea, button, select, [tabindex]')) target.setAttribute('tabindex', '-1');
    target.scrollIntoView?.({ block: 'nearest' });
    target.focus({ preventScroll: true });
  });
}
