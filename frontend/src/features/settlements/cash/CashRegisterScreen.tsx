import { Link } from '@tanstack/react-router';
import { Archive, FileText, Lock, Minus, PenLine, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { downloadSettlementFile, useArchiveCashRegister, useCashRegister, useCashReports, usePaymentJournal, useReopenCashReport } from '@/api/billing/settlements';
import type { CashReportView, CashRegisterView, PaymentRecordStatus, PaymentSummary } from '@/api/billing/settlements-types';
import { isApiError, newIdempotencyKey } from '@/api/http';
import { DataPagination } from '@/components/data/DataPagination';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { DatePicker } from '@/components/forms/DatePicker';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useCan } from '@/lib/access';
import { formatDate, formatDateTime, formatMoney, fromIsoDay, toIsoDay } from '@/lib/format';
import { DetailPage } from '@/patterns/DetailPage';

import { FINANCE_PATHS } from '../finance-paths';
import { PaymentDialog } from '../payments/PaymentDialog';
import { ReasonDialog } from '../ReasonDialog';
import { useSettlementError } from '../settlement-errors';

import { CashRegisterDialog } from './CashRegisterDialog';
import { CloseReportDialog } from './CloseReportDialog';
import { TurnoverIn, TurnoverOut } from './turnover';

const PAGE_SIZE = 20;

/** SCR-F02 Kasa: balance header, "KP" / "KW" / "Zamknij raport", tabs "Dokumenty" and "Raporty kasowe". */
export function CashRegisterScreen({ registerId }: { registerId: string }) {
  const { t } = useTranslation();
  const query = useCashRegister(registerId);
  const back = (
    <BackLink to={FINANCE_PATHS.cash} variant='link'>
      {t('settlement.cash.register.back')}
    </BackLink>
  );
  if (!query.data) {
    const missing = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('settlement.cash.register.title') }}
        state={query.isLoading ? { type: 'loading' } : query.isError && !missing ? { type: 'error', onRetry: () => void query.refetch() } : { type: 'notFound' }}
      >
        {null}
      </DetailPage>
    );
  }
  return <RegisterView key={registerId} register={query.data} back={back} />;
}

function Stat({ label, children, testId }: { label: string; children: React.ReactNode; testId?: string }) {
  return (
    <div className='min-w-0' data-testid={testId}>
      <p className='type-caption text-muted-foreground'>{label}</p>
      <div className='type-heading-3 tabular-nums'>{children}</div>
    </div>
  );
}

function RegisterView({ register, back }: { register: CashRegisterView; back: React.ReactNode }) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const canOperate = useCan('finance.operate');
  const canManage = useCan('finance.manage');
  const archive = useArchiveCashRegister();
  const [dialog, setDialog] = React.useState<'KP' | 'KW' | 'close' | 'edit' | 'archive' | null>(null);
  const [fileError, setFileError] = React.useState<unknown>(null);
  const active = register.status === 'ACTIVE';
  const { actions } = register;
  useCrumbLabel(register.name);

  const downloads = async (kind: 'payment-pdf' | 'report-pdf', id: string) => {
    setFileError(null);
    try {
      await downloadSettlementFile(kind, { id });
    } catch (error) {
      setFileError(error);
    }
  };
  const banner = fileError ?? (archive.error as unknown);

  const headerActions = active ? (
    <>
      {canOperate && actions.canOperate ? (
        <>
          <Button type='button' onClick={() => setDialog('KP')}>
            <Plus aria-hidden />
            KP
          </Button>
          <Button type='button' variant='outline' onClick={() => setDialog('KW')}>
            <Minus aria-hidden />
            KW
          </Button>
        </>
      ) : null}
      {canManage && actions.canCloseReport ? (
        <Button type='button' variant='outline' onClick={() => setDialog('close')}>
          <Lock aria-hidden />
          {t('settlement.cash.register.closeReport')}
        </Button>
      ) : null}
      {canManage ? (
        <Button type='button' variant='ghost' onClick={() => setDialog('edit')}>
          <PenLine aria-hidden />
          {t('settlement.cash.register.edit')}
        </Button>
      ) : null}
      {canManage && actions.canArchive ? (
        <Button type='button' variant='ghost' onClick={() => setDialog('archive')}>
          <Archive aria-hidden />
          {t('settlement.cash.register.archive')}
        </Button>
      ) : null}
    </>
  ) : null;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: register.name,
          status: (
            <>
              <StatusChip tone='neutral' label={register.code} size='md' />
              {!active ? <StatusChip tone='muted' label={t('settlement.registerStatus.ARCHIVED')} size='md' /> : null}
            </>
          ),
          actions: headerActions,
        }}
        above={
          <>
            {banner ? (
              <Notice tone='danger' layout='banner' title={toError(banner).title} role='alert'>
                {toError(banner).description}
              </Notice>
            ) : null}
            {!active ? (
              <Notice tone='info' layout='banner' title={t('settlement.cash.register.archivedTitle')}>
                {t('settlement.cash.register.archivedText')}
              </Notice>
            ) : null}
            <div className='grid grid-cols-2 gap-4 rounded-lg border border-border bg-card p-5 md:grid-cols-4' data-testid='register-summary'>
              <Stat label={t('settlement.cash.register.balance')} testId='register-balance'>
                {formatMoney(register.balance)}
              </Stat>
              <Stat label={t('settlement.cash.register.openFrom')}>{formatDate(register.openFrom)}</Stat>
              <Stat label={t('settlement.cash.register.todayIn')}>
                <TurnoverIn amount={register.today.in} />
              </Stat>
              <Stat label={t('settlement.cash.register.todayOut')}>
                <TurnoverOut amount={register.today.out} />
              </Stat>
            </div>
          </>
        }
      >
        <Tabs defaultValue='documents' className='min-w-0'>
          <TabsList variant='line'>
            <TabsTrigger value='documents'>{t('settlement.cash.register.tabs.documents')}</TabsTrigger>
            <TabsTrigger value='reports'>{t('settlement.cash.register.tabs.reports')}</TabsTrigger>
          </TabsList>
          <TabsContent value='documents' className='pt-4'>
            <DocumentsTab registerId={register.id} onPdf={id => void downloads('payment-pdf', id)} />
          </TabsContent>
          <TabsContent value='reports' className='pt-4'>
            <ReportsTab registerId={register.id} onPdf={id => void downloads('report-pdf', id)} />
          </TabsContent>
        </Tabs>
      </DetailPage>

      <PaymentDialog
        open={dialog === 'KP' || dialog === 'KW'}
        onOpenChange={open => !open && setDialog(null)}
        direction={dialog === 'KW' ? 'OUT' : 'IN'}
        preset={{ method: 'CASH', registerId: register.id }}
      />
      <CloseReportDialog open={dialog === 'close'} onOpenChange={open => !open && setDialog(null)} register={register} />
      <CashRegisterDialog open={dialog === 'edit'} onOpenChange={open => !open && setDialog(null)} register={register} />
      <ConfirmDialog
        open={dialog === 'archive'}
        onOpenChange={open => !open && setDialog(null)}
        type='destructive'
        title={t('settlement.cash.register.archiveTitle', { code: register.code })}
        description={t('settlement.cash.register.archiveText')}
        confirmLabel={t('settlement.cash.register.archiveConfirm')}
        onConfirm={() =>
          archive.mutateAsync({ id: register.id, idempotencyKey: newIdempotencyKey() }).then(
            () => toast.success(t('settlement.cash.register.archived', { code: register.code })),
            () => undefined
          )
        }
      />
    </>
  );
}

const STATUS_VALUES: Array<PaymentRecordStatus | 'ALL'> = ['ALL', 'POSTED', 'CANCELLED'];

function DocumentsTab({ registerId, onPdf }: { registerId: string; onPdf: (id: string) => void }) {
  const { t } = useTranslation();
  const [from, setFrom] = React.useState('');
  const [to, setTo] = React.useState('');
  const [status, setStatus] = React.useState<PaymentRecordStatus | 'ALL'>('ALL');
  const [page, setPage] = React.useState(1);
  const query = usePaymentJournal({ registerId, method: 'CASH', from: from || undefined, to: to || undefined, status: status === 'ALL' ? '' : status, page: page - 1, size: PAGE_SIZE });
  const rows = query.data?.content ?? [];
  const total = query.data?.totalElements ?? 0;
  const filtered = Boolean(from || to || status !== 'ALL');
  const reset = () => {
    setFrom('');
    setTo('');
    setStatus('ALL');
    setPage(1);
  };

  return (
    <div className='flex flex-col gap-3'>
      <div className='flex flex-wrap items-end gap-3'>
        <div className='grid gap-1.5'>
          <span className='type-caption text-muted-foreground'>{t('settlement.cash.docs.from')}</span>
          <DatePicker
            mode='single'
            value={from ? fromIsoDay(from) : undefined}
            onChange={d => {
              setFrom(d ? toIsoDay(d) : '');
              setPage(1);
            }}
            aria-label={t('settlement.cash.docs.from')}
          />
        </div>
        <div className='grid gap-1.5'>
          <span className='type-caption text-muted-foreground'>{t('settlement.cash.docs.to')}</span>
          <DatePicker
            mode='single'
            value={to ? fromIsoDay(to) : undefined}
            onChange={d => {
              setTo(d ? toIsoDay(d) : '');
              setPage(1);
            }}
            aria-label={t('settlement.cash.docs.to')}
          />
        </div>
        <div className='grid gap-1.5'>
          <span className='type-caption text-muted-foreground'>{t('settlement.cash.docs.status')}</span>
          <Select
            value={status}
            onValueChange={value => {
              setStatus(value as PaymentRecordStatus | 'ALL');
              setPage(1);
            }}
          >
            <SelectTrigger className='w-44' aria-label={t('settlement.cash.docs.status')}>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {STATUS_VALUES.map(v => (
                <SelectItem key={v} value={v}>
                  {v === 'ALL' ? t('settlement.cash.docs.statusAll') : t(`settlement.recordStatus.${v}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </div>
        {filtered ? (
          <Button type='button' variant='ghost' onClick={reset}>
            {t('settlement.cash.docs.clear')}
          </Button>
        ) : null}
      </div>

      {query.isError ? (
        <Notice tone='danger' layout='inline' title={t('settlement.cash.docs.loadError')} action={<Button variant='outline' size='sm' onClick={() => void query.refetch()}>{t('settlement.cash.docs.retry')}</Button>} />
      ) : rows.length === 0 && !query.isLoading ? (
        <EmptyState size='inline' icon={FileText} title={t(filtered ? 'settlement.cash.docs.emptyFiltered' : 'settlement.cash.docs.empty')} description={filtered ? undefined : t('settlement.cash.docs.emptyHint')} />
      ) : (
        <div className='overflow-x-auto rounded-lg border border-border bg-card'>
          <Table aria-label={t('settlement.cash.docs.tableLabel')}>
            <TableHeader>
              <TableRow>
                <TableHead>{t('settlement.cash.docs.columns.date')}</TableHead>
                <TableHead>{t('settlement.cash.docs.columns.number')}</TableHead>
                <TableHead>{t('settlement.cash.docs.columns.party')}</TableHead>
                <TableHead className='text-right'>{t('settlement.cash.docs.columns.amount')}</TableHead>
                <TableHead>{t('settlement.cash.docs.columns.status')}</TableHead>
                <TableHead className='w-24' />
              </TableRow>
            </TableHeader>
            <TableBody>
              {rows.map(row => (
                <DocumentRow key={row.id} row={row} onPdf={onPdf} />
              ))}
            </TableBody>
          </Table>
        </div>
      )}
      {total > PAGE_SIZE ? <DataPagination type='simple' page={page} pageSize={PAGE_SIZE} total={total} onPageChange={setPage} /> : null}
    </div>
  );
}

function DocumentRow({ row, onPdf }: { row: PaymentSummary; onPdf: (id: string) => void }) {
  const { t } = useTranslation();
  const cancelled = row.status === 'CANCELLED';
  const sign = row.direction === 'IN' ? '+' : '−';
  const party = row.counterpartyName ?? row.partyName;
  return (
    <TableRow data-testid={`doc-${row.id}`} className={cancelled ? 'text-muted-foreground' : undefined}>
      <TableCell className='whitespace-nowrap'>{formatDate(row.date)}</TableCell>
      <TableCell>
        <Link to={FINANCE_PATHS.payment(row.id)} className={`type-mono text-primary hover:underline ${cancelled ? 'line-through' : ''}`}>
          {row.number}
        </Link>
        {row.docType ? <span className='type-caption ml-2 text-muted-foreground'>{row.docType}</span> : null}
      </TableCell>
      <TableCell className='max-w-[22rem] whitespace-normal break-words'>
        {party ?? t('settlement.cash.docs.noParty')}
        {row.description ? <span className='type-caption block text-muted-foreground'>{row.description}</span> : null}
      </TableCell>
      <TableCell className={`text-right tabular-nums ${cancelled ? 'line-through' : ''}`}>
        {sign}
        {formatMoney(row.amount)}
      </TableCell>
      <TableCell>
        <div className='flex flex-wrap gap-1'>
          {cancelled ? <StatusChip tone='danger' label={t('settlement.recordStatus.CANCELLED')} /> : null}
          {row.warnings.map(w => (
            <span key={w} title={t(`settlement.warning.${w}`)}>
              <StatusChip tone='warning' label={t(`settlement.cash.docs.warningShort.${w}`)} />
            </span>
          ))}
        </div>
      </TableCell>
      <TableCell className='text-right'>
        {row.docType ? (
          <Button type='button' variant='ghost' size='sm' onClick={() => onPdf(row.id)} aria-label={t('settlement.cash.docs.pdfFor', { number: row.number })}>
            <FileText aria-hidden />
            PDF
          </Button>
        ) : null}
      </TableCell>
    </TableRow>
  );
}

function ReportsTab({ registerId, onPdf }: { registerId: string; onPdf: (id: string) => void }) {
  const { t } = useTranslation();
  const canReopen = useCan('finance.reopen');
  const [page, setPage] = React.useState(1);
  const [reopening, setReopening] = React.useState<CashReportView | null>(null);
  const query = useCashReports(registerId, page - 1, PAGE_SIZE);
  const reopen = useReopenCashReport();
  const reports = query.data?.content ?? [];
  const total = query.data?.totalElements ?? 0;

  if (query.isError) {
    return <Notice tone='danger' layout='inline' title={t('settlement.cash.reports.loadError')} action={<Button variant='outline' size='sm' onClick={() => void query.refetch()}>{t('settlement.cash.docs.retry')}</Button>} />;
  }
  if (reports.length === 0 && !query.isLoading) {
    return <EmptyState size='inline' icon={Lock} title={t('settlement.cash.reports.empty')} description={t('settlement.cash.reports.emptyHint')} />;
  }
  return (
    <div className='flex flex-col gap-3'>
      <div className='overflow-x-auto rounded-lg border border-border bg-card'>
        <Table aria-label={t('settlement.cash.reports.tableLabel')}>
          <TableHeader>
            <TableRow>
              <TableHead>{t('settlement.cash.reports.columns.number')}</TableHead>
              <TableHead>{t('settlement.cash.reports.columns.period')}</TableHead>
              <TableHead className='text-right'>{t('settlement.cash.reports.columns.opening')}</TableHead>
              <TableHead className='text-right'>{t('settlement.cash.reports.columns.in')}</TableHead>
              <TableHead className='text-right'>{t('settlement.cash.reports.columns.out')}</TableHead>
              <TableHead className='text-right'>{t('settlement.cash.reports.columns.closing')}</TableHead>
              <TableHead>{t('settlement.cash.reports.columns.status')}</TableHead>
              <TableHead />
            </TableRow>
          </TableHeader>
          <TableBody>
            {reports.map((report, index) => (
              <TableRow key={report.id} data-testid={`report-${report.id}`}>
                <TableCell className='type-mono whitespace-nowrap'>{report.number}</TableCell>
                <TableCell>
                  {formatDate(report.periodFrom)} – {formatDate(report.periodTo)}
                  {report.reopenedAt ? <span className='type-caption block text-muted-foreground'>{t('settlement.cash.reports.reopenedAt', { at: formatDateTime(report.reopenedAt) })}</span> : null}
                </TableCell>
                <TableCell className='text-right tabular-nums'>{formatMoney(report.openingBalance)}</TableCell>
                <TableCell className='text-right tabular-nums'>{formatMoney(report.totalIn)}</TableCell>
                <TableCell className='text-right tabular-nums'>{formatMoney(report.totalOut)}</TableCell>
                <TableCell className='text-right tabular-nums'>{formatMoney(report.closingBalance)}</TableCell>
                <TableCell>
                  <StatusChip tone={report.status === 'CLOSED' ? 'success' : 'warning'} label={t(`settlement.reportStatus.${report.status}`)} />
                </TableCell>
                <TableCell>
                  <div className='flex justify-end gap-1 whitespace-nowrap'>
                    <Button type='button' variant='ghost' size='sm' onClick={() => onPdf(report.id)} aria-label='PDF' title={t('settlement.cash.reports.pdfFor', { number: report.number })}>
                      <FileText aria-hidden />
                      PDF
                    </Button>
                    {/* only the owner, only the latest report of the register (the first row of the first page) */}
                    {canReopen && report.actions.canReopen && page === 1 && index === 0 ? (
                      <Button type='button' variant='outline' size='sm' onClick={() => setReopening(report)}>
                        {t('settlement.cash.reports.reopen')}
                      </Button>
                    ) : null}
                  </div>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
      {total > PAGE_SIZE ? <DataPagination type='simple' page={page} pageSize={PAGE_SIZE} total={total} onPageChange={setPage} /> : null}
      <ReasonDialog
        open={reopening !== null}
        onOpenChange={open => !open && setReopening(null)}
        title={t('settlement.cash.reports.reopenTitle', { number: reopening?.number ?? '' })}
        description={t('settlement.cash.reports.reopenText')}
        confirmLabel={t('settlement.cash.reports.reopen')}
        onConfirm={(reason, idempotencyKey) =>
          reopen.mutateAsync({ id: reopening!.id, input: { reason }, idempotencyKey }).then(view => {
            toast.success(t('settlement.cash.reports.reopened', { number: view.number }));
          })
        }
      />
    </div>
  );
}
