import { useBlocker } from '@tanstack/react-router';
import * as React from 'react';

import { UnsavedChangesDialog } from './UnsavedChangesDialog';

export interface UnsavedChangesGuardOptions {
  /** Block navigation while true (e.g. `form.formState.isDirty`). */
  when: boolean;
  /** Saves the draft; navigation continues when it resolves, the dialog stays open when it rejects. */
  onSaveDraft?: () => Promise<unknown> | void;
  /** Context line of the dialog (wizard name · step). */
  context?: React.ReactNode;
}

/**
 * DLG-012 guard for forms and wizards (82 §3: "uchodzenie z kreatora → DLG-012"). Blocks route changes to
 * another pathname (search-only changes such as `?dialog=` pass) and the browser unload while dirty.
 *
 *   const guard = useUnsavedChangesGuard({ when: form.formState.isDirty, onSaveDraft: saveDraft });
 *   return <>{form}{guard.dialog}</>;
 */
export function useUnsavedChangesGuard({ when, onSaveDraft, context }: UnsavedChangesGuardOptions) {
  const [saving, setSaving] = React.useState(false);
  const blocker = useBlocker({
    shouldBlockFn: ({ current, next }) => when && current.pathname !== next.pathname,
    enableBeforeUnload: () => when,
    withResolver: true,
  });

  const open = blocker.status === 'blocked';

  const saveAndLeave = onSaveDraft
    ? async () => {
        setSaving(true);
        try {
          await onSaveDraft();
          blocker.proceed?.();
        } catch {
          // keep the dialog open; the caller surfaces the error
        } finally {
          setSaving(false);
        }
      }
    : undefined;

  const dialog = (
    <UnsavedChangesDialog
      open={open}
      onStay={() => blocker.reset?.()}
      onDiscard={() => blocker.proceed?.()}
      onSaveDraft={saveAndLeave ? () => void saveAndLeave() : undefined}
      savingDraft={saving}
      context={context}
    />
  );

  return { blocked: open, dialog, proceed: blocker.proceed, reset: blocker.reset };
}
