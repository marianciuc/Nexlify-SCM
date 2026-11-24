import { Save, Trash2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';

export interface UnsavedChangesDialogProps {
  open: boolean;
  /** "Zostań" (Escape / backdrop as well). */
  onStay: () => void;
  /** "Odrzuć zmiany" — leave without saving. */
  onDiscard: () => void;
  /** "Zapisz szkic i wyjdź" — hidden when the form has no drafts. */
  onSaveDraft?: () => void;
  savingDraft?: boolean;
  /** Context line under the title: `Zapytanie „Opakowania na grudzień 2026” · krok 1 z 3`. */
  context?: React.ReactNode;
}

/** DLG-012 Niezapisane zmiany (Dialog md 560, 84 DLG-012.01–03). Use via {@link useUnsavedChangesGuard}. */
export function UnsavedChangesDialog({ open, onStay, onDiscard, onSaveDraft, savingDraft, context }: UnsavedChangesDialogProps) {
  const { t } = useTranslation();
  return (
    <Dialog open={open} onOpenChange={(next) => (!next && !savingDraft ? onStay() : undefined)}>
      <DialogContent data-slot='unsaved-changes-dialog' className='gap-4 sm:max-w-140'>
        <DialogHeader className='gap-1 pr-8'>
          <DialogTitle className='type-heading-3'>{t('shell.unsaved.title')}</DialogTitle>
          {context ? <p className='type-caption text-muted-foreground'>{context}</p> : null}
        </DialogHeader>
        <DialogDescription className='type-body text-foreground'>
          {onSaveDraft ? t('shell.unsaved.textWithDraft') : t('shell.unsaved.text')}
        </DialogDescription>
        <DialogFooter className='gap-2 sm:space-x-0'>
          <Button variant='ghost' onClick={onStay} disabled={savingDraft}>
            {t('shell.unsaved.stay')}
          </Button>
          <Button variant='outline' onClick={onDiscard} disabled={savingDraft}>
            <Trash2 aria-hidden />
            {t('shell.unsaved.discard')}
          </Button>
          {onSaveDraft ? (
            <Button onClick={onSaveDraft} loading={savingDraft}>
              <Save aria-hidden />
              {t('shell.unsaved.saveDraft')}
            </Button>
          ) : null}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
UnsavedChangesDialog.displayName = 'UnsavedChangesDialog';
