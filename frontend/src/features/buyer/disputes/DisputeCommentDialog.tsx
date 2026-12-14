import { zodResolver } from '@hookform/resolvers/zod';
import { Send } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useAddDisputeCommentMutation } from '@/api/orders/buyer-docs-queries';
import type { BuyerDispute } from '@/api/orders/buyer-docs-types';
import { FormFieldTextarea } from '@/components/forms/common/FormFieldTextarea';
import { FileUpload, type UploadItem } from '@/components/forms/FileUpload';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';

import { apiErrorCopy, errorCodeLabel, type ApiErrorCopy } from '../shared/api-error';

export interface DisputeCommentDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  dispute: BuyerDispute;
}

/** SCR-123.01 Dodaj komentarz / zdjęcie → toast "Dodano komentarz"; the comment lands in "Wiadomości". */
export function DisputeCommentDialog({ open, onOpenChange, dispute }: DisputeCommentDialogProps) {
  const { t } = useTranslation();
  const add = useAddDisputeCommentMutation();
  const [files, setFiles] = React.useState<UploadItem[]>([]);
  const [error, setError] = React.useState<ApiErrorCopy | null>(null);
  const schema = React.useMemo(() => z.object({ text: z.string().trim().min(5, t('buyer.dispute.comment.min')).max(500) }), [t]);
  const form = useForm<z.infer<typeof schema>>({ resolver: zodResolver(schema), defaultValues: { text: '' } });

  React.useEffect(() => {
    if (open) {
      form.reset({ text: '' });
      setFiles([]);
      setError(null);
    }
  }, [open, form]);

  const onValid = async ({ text }: { text: string }) => {
    try {
      const suffix = files.length ? ` (${files.map((f) => f.name).join(', ')})` : '';
      await add.mutateAsync({ disputeId: dispute.id, text: `${text.trim()}${suffix}` });
      onOpenChange(false);
      toast.success(t('buyer.dispute.comment.toast'), { description: dispute.number });
    } catch (e) {
      setError(apiErrorCopy(t, e));
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.dispute.comment.title')}
      description={t('buyer.dispute.comment.description', { number: dispute.number })}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('buyer.dispute.comment.submit')}
        </>
      }
      submitting={add.isPending}
      error={error ? { title: error.title, description: <span className='type-mono'>{errorCodeLabel(error)}</span> } : null}
      onSubmit={form.handleSubmit(onValid)}
    >
      <Form {...form}>
        <FormFieldTextarea
          control={form.control}
          name='text'
          required
          label={t('buyer.dispute.comment.label')}
          placeholder={t('buyer.dispute.comment.placeholder')}
          maxLength={500}
          showCount
          rows={4}
        />
        <FileUpload
          label={t('buyer.dispute.comment.photos')}
          multiple
          items={files}
          accept={['image/jpeg', 'image/png']}
          onFilesSelected={(selected) =>
            setFiles((prev) => [...prev, ...selected.map((f) => ({ id: `${f.name}-${f.size}`, name: f.name, size: f.size, status: 'done' as const }))])
          }
          onRemove={(id) => setFiles((prev) => prev.filter((f) => f.id !== id))}
        />
      </Form>
    </FormDialog>
  );
}
