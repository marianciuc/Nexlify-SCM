import { useMatch } from '@tanstack/react-router';
import * as React from 'react';
import { create } from 'zustand';

/**
 * Human labels for record crumbs. A detail screen knows the name of the entity behind an opaque URL id
 * (offer id, company id, slug…); it registers it here and `ShellBreadcrumbs` shows it instead of the raw id.
 * Labels are keyed by the route match pathname, so a label never leaks onto another screen, and are removed
 * when the screen unmounts.
 */
interface CrumbLabelState {
  labels: Record<string, string>;
  set: (path: string, label: string) => void;
  clear: (path: string, label: string) => void;
}

export const normalizeCrumbPath = (path: string) =>
  path.length > 1 ? path.replace(/\/+$/, '') : path;

export const useCrumbLabelStore = create<CrumbLabelState>(set => ({
  labels: {},
  set: (path, label) =>
    set(s => (s.labels[path] === label ? s : { labels: { ...s.labels, [path]: label } })),
  clear: (path, label) =>
    set(s => {
      // Only remove our own label: a newer screen on the same path may already have replaced it.
      if (s.labels[path] !== label) return s;
      const rest = { ...s.labels };
      delete rest[path];
      return { labels: rest };
    }),
}));

/** Registers `label` for the crumb of `path` while mounted. Empty/undefined label → no override. */
export function useCrumbLabelAt(path: string | undefined, label: string | null | undefined) {
  const key = path ? normalizeCrumbPath(path) : undefined;
  const text = label?.trim() || undefined;
  React.useEffect(() => {
    if (!key || !text) return;
    useCrumbLabelStore.getState().set(key, text);
    return () => useCrumbLabelStore.getState().clear(key, text);
  }, [key, text]);
}

/**
 * Sets the label of the current screen's record crumb (call it in a detail screen once its data is loaded),
 * e.g. `useCrumbLabel(offer?.productName)`. Until the label is known the crumb shows the URL param as before.
 */
export function useCrumbLabel(label: string | null | undefined) {
  const path = useMatch({ strict: false, select: match => match.pathname });
  useCrumbLabelAt(path, label);
}

/** The registered label for a crumb path, if any (read by `ShellBreadcrumbs`). */
export function useRegisteredCrumbLabel(path: string | undefined): string | undefined {
  return useCrumbLabelStore(s => (path ? s.labels[normalizeCrumbPath(path)] : undefined));
}
