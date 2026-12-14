/**
 * URL-addressable overlays (spec C-3): `?dialog=DLG-108` opens the overlay, closing removes the param.
 * Opening pushes a history entry (Back closes the dialog); closing replaces it. Other search params are kept.
 *
 *   const pay = useUrlDialog('DLG-108');
 *   <Button onClick={pay.openDialog}>Opłać zamówienie</Button>
 *   <FormDialog open={pay.open} onOpenChange={pay.onOpenChange} … />
 */
import { useRouter, useRouterState } from '@tanstack/react-router';
import * as React from 'react';

export const DIALOG_SEARCH_PARAM = 'dialog';

type SearchRecord = Record<string, unknown>;

export interface UrlDialogState {
  open: boolean;
  openDialog: () => void;
  closeDialog: () => void;
  onOpenChange: (open: boolean) => void;
}

export function useUrlDialog(id: string): UrlDialogState {
  const router = useRouter();
  const current = useRouterState({
    select: state => {
      const value = (state.location.search as SearchRecord)[DIALOG_SEARCH_PARAM];
      return typeof value === 'string' ? value : '';
    },
  });
  const open = current === id;

  const setParam = React.useCallback(
    (value: string | undefined, replace: boolean) => {
      void router.navigate({
        to: '.',
        // Typed per route at call sites; this hook is route-agnostic, hence the cast.
        search: ((prev: SearchRecord) => {
          const next = { ...prev };
          if (value === undefined) delete next[DIALOG_SEARCH_PARAM];
          else next[DIALOG_SEARCH_PARAM] = value;
          return next;
        }) as never,
        replace,
        resetScroll: false,
      });
    },
    [router]
  );

  const openDialog = React.useCallback(() => setParam(id, false), [id, setParam]);
  const closeDialog = React.useCallback(() => {
    if (open) setParam(undefined, true);
  }, [open, setParam]);
  const onOpenChange = React.useCallback((next: boolean) => (next ? openDialog() : closeDialog()), [openDialog, closeDialog]);

  return { open, openDialog, closeDialog, onOpenChange };
}
