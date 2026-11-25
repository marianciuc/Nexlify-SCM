import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Ban, Check, Copy, History, KeyRound, Pencil, Plus, RefreshCw, Save, Send, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  WEBHOOK_EVENTS,
  useResendDeliveryMutation,
  useRotateWebhookSecretMutation,
  useSaveWebhookMutation,
  useTestWebhookMutation,
  useWebhookDeliveriesQuery,
  useWebhooksQuery,
  type Webhook,
  type WebhookDelivery,
  type WebhookEvent,
  type WebhookStatus,
  type WebhookTestResult,
} from '@/api/company';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, MonoCell, TextCell } from '@/components/data/DataTableCells';
import { WebhookDeliveryRow, type WebhookDeliveryState } from '@/components/domain/platform';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Field } from '@/components/forms';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip, type StatusTone } from '@/components/status';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { InfoNote, Notice } from '@/features/supplier/common';
import { formatDateTime, formatNumber } from '@/lib/format';
import { StateFrame } from '@/patterns';

import { CheckRow, InfoDialog, companyError, useCopyToClipboard } from '../common';

const STATUS_CHIP: Record<WebhookStatus, { tone: StatusTone; icon: LucideIcon }> = {
  ACTIVE: { tone: 'success', icon: Check },
  RETRYING: { tone: 'warning', icon: RefreshCw },
  DISABLED: { tone: 'neutral', icon: Ban },
};

export const DELIVERY_STATE: Record<WebhookDelivery['status'], WebhookDeliveryState> = { DELIVERED: 'Success', RETRYING: 'Retrying', FAILED: 'Failed' };

const column = createColumnHelper<Webhook>();

/** SCR-810 Webhooki (`/company/integrations/webhooks`, OWN) with DLG-812 / DLG-813 / DLG-814. */
export function WebhooksScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useWebhooksQuery();
  const deliveriesQuery = useWebhookDeliveriesQuery('all');
  const resend = useResendDeliveryMutation();
  const editDialog = useUrlDialog('DLG-812');
  const testDialog = useUrlDialog('DLG-813');
  const secretDialog = useUrlDialog('DLG-814');
  const [target, setTarget] = React.useState<string | 'new' | null>(null);
  const webhooks = React.useMemo(() => query.data ?? [], [query.data]);
  // Deep links open on the first subscription (the subject of the Figma frames); DLG-812 opens empty.
  const selected = webhooks.find((w) => w.id === target) ?? webhooks[0];
  const editing = target === 'new' || target === null ? null : (webhooks.find((w) => w.id === target) ?? null);

  const openLog = React.useCallback((id: string) => void navigate({ to: '/company/integrations/webhooks/$id/log', params: { id }, search: {} }), [navigate]);

  const columns = React.useMemo<DataTableColumn<Webhook>[]>(
    () => [
      column.accessor('url', {
        header: t('company.webhooks.columns.url'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', mobile: 'title' },
      }),
      column.accessor('events', {
        header: t('company.webhooks.columns.events'),
        cell: (info) => <TextCell className='whitespace-normal'>{info.getValue().join(', ')}</TextCell>,
        enableSorting: false,
        meta: { width: '260px', mobile: 'subtitle' },
      }),
      column.accessor('lastDeliveryAt', {
        header: t('company.webhooks.columns.lastDelivery'),
        cell: (info) => {
          const w = info.row.original;
          const text = w.lastDeliveryAt ? t('company.webhooks.lastDelivery', { date: formatDateTime(w.lastDeliveryAt), code: w.lastCode ?? '—' }) : '—';
          return <TextCell title={text}>{text}</TextCell>;
        },
        enableSorting: false,
        meta: { width: '190px' },
      }),
      column.accessor('status', {
        header: t('company.webhooks.columns.status'),
        cell: (info) => {
          const chip = STATUS_CHIP[info.getValue() as WebhookStatus];
          return <StatusChip tone={chip.tone} icon={chip.icon} label={t(`company.webhooks.status.${info.getValue()}`)} data-webhook-status={info.getValue()} />;
        },
        enableSorting: false,
        meta: { type: 'status', width: '140px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => {
          const w = info.row.original;
          const openWith = (dialog: { openDialog: () => void }) => () => {
            setTarget(w.id);
            dialog.openDialog();
          };
          return (
            <ActionsCell
              actions={[
                { label: t('company.webhooks.actions.test'), icon: Send, onSelect: openWith(testDialog) },
                { label: t('company.webhooks.actions.log'), icon: History, onSelect: () => openLog(w.id) },
                { label: t('company.webhooks.actions.secret'), icon: KeyRound, onSelect: openWith(secretDialog) },
                { label: t('company.webhooks.actions.edit'), icon: Pencil, separated: true, onSelect: openWith(editDialog) },
              ]}
            />
          );
        },
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [editDialog, openLog, secretDialog, t, testDialog]
  );

  const empty = query.isSuccess && webhooks.length === 0;
  const recent = (deliveriesQuery.data ?? []).filter((d) => d.status !== 'FAILED').slice(0, 3);

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <PageHeader
        type='list'
        title={t('company.webhooks.title')}
        subtitle={t('company.webhooks.subtitle')}
        actions={
          <>
            <Link to='/company/integrations/webhooks/$id/log' params={{ id: 'all' }} className={buttonVariants({ variant: 'outline' })}>
              <History aria-hidden />
              {t('company.webhooks.log')}
            </Link>
            <Button
              onClick={() => {
                setTarget('new');
                editDialog.openDialog();
              }}
            >
              <Plus aria-hidden />
              {t('company.webhooks.new')}
            </Button>
          </>
        }
      />
      {query.isError ? (
        <StateFrame type='error' title={t('company.webhooks.loadError')} onRetry={() => void query.refetch()} />
      ) : empty ? (
        <EmptyState size='page' title={t('company.webhooks.emptyTitle')} />
      ) : (
        <>
          <DataTable label={t('company.webhooks.tableLabel')} columns={columns} data={webhooks} getRowId={(row) => row.id} loading={query.isLoading} loadingRows={3} />
          <Section title={t('company.webhooks.recent.title')} flush contentClassName='px-1 pt-2 pb-3'>
            {deliveriesQuery.isLoading ? (
              <StateFrame type='loading' size='section' loadingCount={3} className='px-4' />
            ) : recent.length === 0 ? (
              <p className='type-body px-4 py-3 text-muted-foreground'>{t('company.webhooks.recent.empty')}</p>
            ) : (
              recent.map((d) => (
                <WebhookDeliveryRow
                  key={d.id}
                  state={DELIVERY_STATE[d.status]}
                  httpStatus={d.code}
                  event={d.event}
                  url={d.url}
                  attempt={d.attempt}
                  maxAttempts={d.maxAttempts}
                  durationMs={d.durationMs ?? undefined}
                  nextAttemptAt={d.nextAttemptAt ?? undefined}
                  deliveredAt={d.at}
                  retrying={resend.isPending && resend.variables === d.id}
                  onRetry={() => resend.mutate(d.id, { onSuccess: () => toast.success(t('company.webhooks.resent')) })}
                  onDetails={() => openLog(d.webhookId)}
                />
              ))
            )}
          </Section>
        </>
      )}
      <WebhookDialog open={editDialog.open} onOpenChange={editDialog.onOpenChange} webhook={editing} />
      {selected ? (
        <>
          <TestWebhookDialog open={testDialog.open} onOpenChange={testDialog.onOpenChange} webhook={selected} />
          <SecretDialog open={secretDialog.open} onOpenChange={secretDialog.onOpenChange} webhook={selected} />
        </>
      ) : null}
    </div>
  );
}

/** DLG-812 Webhook — create / edit (422 WEBHOOK_URL_FORBIDDEN). */
function WebhookDialog({ open, onOpenChange, webhook }: { open: boolean; onOpenChange: (open: boolean) => void; webhook: Webhook | null }) {
  const { t } = useTranslation();
  const save = useSaveWebhookMutation();
  const [url, setUrl] = React.useState('');
  const [events, setEvents] = React.useState<WebhookEvent[]>([]);
  const [errors, setErrors] = React.useState<{ url?: string; events?: string }>({});
  const { reset } = save;

  React.useEffect(() => {
    if (open) {
      setUrl(webhook?.url ?? '');
      setEvents(webhook?.events ?? ['order.status_changed']);
      setErrors({});
      reset();
    }
  }, [open, webhook, reset]);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t(webhook ? 'company.webhooks.dialog.titleEdit' : 'company.webhooks.dialog.titleNew')}
      description={t('company.webhooks.dialog.description')}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('company.webhooks.dialog.submit')}
        </>
      }
      submitting={save.isPending}
      error={companyError(t, save.error)}
      onSubmit={() => {
        const next = {
          url: url.trim() ? undefined : t('company.webhooks.dialog.validation.url'),
          events: events.length ? undefined : t('company.webhooks.dialog.validation.events'),
        };
        setErrors(next);
        if (next.url || next.events) return;
        save.mutate(
          { id: webhook?.id, url, events: WEBHOOK_EVENTS.filter((e) => events.includes(e)) },
          {
            onSuccess: () => {
              toast.success(t('company.webhooks.dialog.saved'));
              onOpenChange(false);
            },
          }
        );
      }}
    >
      <Field label={t('company.webhooks.dialog.url')} required hint={t('company.webhooks.dialog.urlHint')} error={errors.url}>
        <Input
          type='url'
          value={url}
          autoComplete='off'
          spellCheck={false}
          placeholder='https://'
          onChange={(e) => {
            setUrl(e.target.value);
            setErrors((prev) => ({ ...prev, url: undefined }));
            if (save.isError) reset();
          }}
        />
      </Field>
      <fieldset className='grid gap-3'>
        <legend className='mb-3 type-heading-3 text-foreground'>{t('company.webhooks.dialog.events')}</legend>
        {WEBHOOK_EVENTS.map((event) => (
          <CheckRow
            key={event}
            checked={events.includes(event)}
            onCheckedChange={(checked) => {
              setEvents((prev) => (checked ? [...prev, event] : prev.filter((e) => e !== event)));
              setErrors((prev) => ({ ...prev, events: undefined }));
            }}
            label={event}
          />
        ))}
        {errors.events ? (
          <p role='alert' className='type-caption text-destructive'>
            {errors.events}
          </p>
        ) : null}
      </fieldset>
    </FormDialog>
  );
}

/** DLG-813 Test webhooka — sends a signed test event and shows the answer (S1 200 OK / X1 5xx + retries). */
function TestWebhookDialog({ open, onOpenChange, webhook }: { open: boolean; onOpenChange: (open: boolean) => void; webhook: Webhook }) {
  const { t } = useTranslation();
  const test = useTestWebhookMutation();
  const [event, setEvent] = React.useState<WebhookEvent>(webhook.events[0] ?? 'order.status_changed');
  const [result, setResult] = React.useState<WebhookTestResult | null>(null);
  const { reset } = test;

  React.useEffect(() => {
    if (open) {
      setEvent(webhook.events[0] ?? 'order.status_changed');
      setResult(null);
      reset();
    }
    // Reset per dialog session / subscription, not on every refetch of the list.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, webhook.id, reset]);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.webhooks.testDialog.title')}
      description={webhook.url}
      cancelLabel={t('company.webhooks.testDialog.close')}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('company.webhooks.testDialog.submit')}
        </>
      }
      submitting={test.isPending}
      error={companyError(t, test.error)}
      onSubmit={() => {
        setResult(null);
        test.mutate({ webhookId: webhook.id, event }, { onSuccess: setResult });
      }}
    >
      <Field label={t('company.webhooks.testDialog.event')}>
        <Select value={event} onValueChange={(value) => setEvent(value as WebhookEvent)}>
          <SelectTrigger className='w-full font-mono sm:w-60'>
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {webhook.events.map((option) => (
              <SelectItem key={option} value={option} className='font-mono'>
                {option}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </Field>
      {result ? (
        <div data-test-result={result.ok ? 'ok' : 'fail'}>
          {result.ok ? (
            <Notice tone='success' title={t('company.webhooks.testDialog.okTitle', { code: result.code, ms: formatNumber(result.durationMs) })}>
              {t('company.webhooks.testDialog.okText')}
            </Notice>
          ) : (
            <Notice tone='danger' title={t('company.webhooks.testDialog.failTitle')}>
              {t('company.webhooks.testDialog.failText')}
            </Notice>
          )}
        </div>
      ) : null}
      <div className='grid gap-2 rounded-md border border-border bg-muted px-4 py-3.5'>
        <h3 className='type-heading-3 text-foreground'>{t('company.webhooks.testDialog.response')}</h3>
        {result ? (
          <pre className='type-mono overflow-x-auto whitespace-pre-wrap break-all text-foreground'>{result.body}</pre>
        ) : (
          <p className='type-caption text-muted-foreground'>{t('company.webhooks.testDialog.responseEmpty')}</p>
        )}
      </div>
    </FormDialog>
  );
}

/** DLG-814 Sekret HMAC — masked secret, signature recipe, rotation (confirmed in DLG-011). */
function SecretDialog({ open, onOpenChange, webhook }: { open: boolean; onOpenChange: (open: boolean) => void; webhook: Webhook }) {
  const { t } = useTranslation();
  const rotate = useRotateWebhookSecretMutation();
  const copy = useCopyToClipboard();
  const [confirming, setConfirming] = React.useState(false);
  const [fresh, setFresh] = React.useState<string | null>(null);

  React.useEffect(() => {
    if (open) setFresh(null);
  }, [open, webhook.id]);

  return (
    <>
      <InfoDialog
        open={open && !confirming}
        onOpenChange={onOpenChange}
        title={t('company.webhooks.secretDialog.title')}
        description={t('company.webhooks.secretDialog.description', { name: webhook.name })}
        footer={
          <>
            <Button variant='outline' onClick={() => setConfirming(true)}>
              <RefreshCw aria-hidden />
              {t('company.webhooks.secretDialog.rotate')}
            </Button>
            {/* The stored secret is never sent again — only a freshly generated one can be copied. */}
            <Button disabled={!fresh} title={fresh ? undefined : t('company.webhooks.secretDialog.secretHint')} onClick={() => fresh && void copy(fresh, t('company.webhooks.secretDialog.copied'))}>
              <Copy aria-hidden />
              {t('company.webhooks.secretDialog.copy')}
            </Button>
          </>
        }
      >
        <Field label={t('company.webhooks.secretDialog.secret')} hint={t('company.webhooks.secretDialog.secretHint')}>
          <Input readOnly value={fresh ?? webhook.secretMask} className='font-mono' data-fresh={fresh ? '' : undefined} />
        </Field>
        <div className='grid gap-2 rounded-lg border border-border px-5 py-4'>
          <h3 className='type-heading-3 text-foreground'>{t('company.webhooks.secretDialog.verification')}</h3>
          <KeyValueList
            items={[
              { id: 'algorithm', label: t('company.webhooks.secretDialog.algorithm'), value: 'HMAC-SHA256' },
              { id: 'content', label: t('company.webhooks.secretDialog.content'), value: 'timestamp + "." + body', mono: true },
              { id: 'tolerance', label: t('company.webhooks.secretDialog.tolerance'), value: t('company.webhooks.secretDialog.toleranceValue') },
              { id: 'header', label: t('company.webhooks.secretDialog.header'), value: 'X-Nexlify-Signature: t=…, v1=…', mono: true },
            ]}
          />
        </div>
        <InfoNote icon={RefreshCw}>{t('company.webhooks.secretDialog.rotationNote')}</InfoNote>
      </InfoDialog>
      <ConfirmDialog
        open={open && confirming}
        onOpenChange={(next) => !next && setConfirming(false)}
        title={t('company.webhooks.secretDialog.confirm.title')}
        description={t('company.webhooks.secretDialog.confirm.description')}
        confirmLabel={t('company.webhooks.secretDialog.confirm.confirm')}
        cancelLabel={t('company.webhooks.secretDialog.confirm.cancel')}
        onConfirm={() =>
          rotate.mutateAsync(webhook.id).then(
            ({ secret }) => {
              setFresh(secret);
              toast.success(t('company.webhooks.secretDialog.rotated'));
            },
            (error: unknown) => {
              toast.error(companyError(t, error)?.title ?? t('company.errors.generic.title'));
              throw error;
            }
          )
        }
      />
    </>
  );
}

