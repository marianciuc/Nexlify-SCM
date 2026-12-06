import { Link } from '@tanstack/react-router';
import { CheckCircle2, Download, FileSpreadsheet, Upload } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  OPENING_MAX_CELL,
  OPENING_MAX_FILE_BYTES,
  OPENING_MAX_ROWS,
  downloadOpeningTemplate,
  isRetryableApply,
  openingFileInput,
  openingKeyOf,
  rememberedJobIds,
  useApplyOpeningMutation,
  useOpeningJobsByIdQuery,
  useOpeningJobsQuery,
  useValidateOpeningMutation,
  type OpeningFileInput,
  type OpeningJob,
  type OpeningReport,
} from '@/api/warehouse/opening-stock';
import { Notice } from '@/components/feedback/Notice';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { useCan } from '@/lib/access';
import { formatDateTime, formatNumber } from '@/lib/format';
import useAuthStore from '@/service/auth/auth-store';

import { useWarehouseError } from '../shared/errors';
import { OperationErrorBanner } from '../shared/OperationErrorBanner';
import { useUserLabel } from '../shared/user-label';

/** A file picked by the user together with the idempotency key of its apply (a new file takes a new key). */
interface Picked {
  input: OpeningFileInput;
  key: string;
}

function saveBlob(blob: Blob, fileName: string) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = fileName;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function DocumentLinks({ numbers }: { numbers: string[] }) {
  if (numbers.length === 0) return <span>—</span>;
  return (
    <span className='flex flex-wrap gap-x-3 gap-y-1'>
      {numbers.map(number => (
        <Link
          key={number}
          to='/supplier/inventory/documents/$docId'
          params={{ docId: number }}
          className='font-mono text-primary hover:underline'
        >
          {number}
        </Link>
      ))}
    </span>
  );
}

/** SCR-322 Import stanów otwarcia: template, file, validation (nothing stored), apply, history. */
export function OpeningStockScreen() {
  const { t } = useTranslation();
  const canImport = useCan('openingStock.import');
  const isAdmin = useCan('company.users');
  const userId = useAuthStore(state => state.userData?.id);
  const userLabel = useUserLabel();
  const toError = useWarehouseError();
  const validate = useValidateOpeningMutation();
  const apply = useApplyOpeningMutation(userId);
  const [picked, setPicked] = React.useState<Picked | null>(null);
  const [report, setReport] = React.useState<OpeningReport | null>(null);
  const [applied, setApplied] = React.useState<{ jobId: string; fileName: string; report: OpeningReport } | null>(null);
  const [readError, setReadError] = React.useState<string | null>(null);
  const [templateError, setTemplateError] = React.useState<ReturnType<typeof toError>>(null);
  const fileRef = React.useRef<HTMLInputElement>(null);

  const adminJobs = useOpeningJobsQuery(isAdmin);
  const remembered = React.useMemo(() => rememberedJobIds(userId), [userId, apply.isSuccess]);
  const ownJobs = useOpeningJobsByIdQuery(remembered, !isAdmin);
  const jobs: OpeningJob[] = (isAdmin ? adminJobs.data : ownJobs.data) ?? [];

  const historyFailure = isAdmin ? adminJobs.error : ownJobs.error;
  const historyError = historyFailure ? toError(historyFailure) : null;

  const onFile = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;
    setReport(null);
    setApplied(null);
    setReadError(null);
    validate.reset();
    apply.reset();
    if (!/\.(csv|xlsx)$/i.test(file.name)) return setReadError(t('warehouse.openingStock.errors.type'));
    if (file.size > OPENING_MAX_FILE_BYTES) return setReadError(t('warehouse.openingStock.errors.size'));
    try {
      const input = await openingFileInput(file);
      // the key comes from the file's bytes: the same file keeps its key (also after a reload), another file gets another
      const next: Picked = { input, key: await openingKeyOf(file) };
      setPicked(next);
      validate.mutate(input, { onSuccess: setReport });
    } catch {
      setReadError(t('warehouse.openingStock.errors.read'));
    }
  };

  // closing the tab while the import is being posted would leave the user guessing whether it happened
  React.useEffect(() => {
    if (!apply.isPending) return undefined;
    const warn = (event: BeforeUnloadEvent) => {
      event.preventDefault();
      event.returnValue = '';
    };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [apply.isPending]);

  const onApply = () => {
    if (!picked) return;
    apply.mutate(
      { file: picked.input, idempotencyKey: picked.key },
      {
        onSuccess: outcome => {
          if (outcome.applied) {
            setApplied({ jobId: outcome.result.jobId, fileName: outcome.result.fileName, report: outcome.result.report });
            setPicked(null);
            setReport(null);
          } else {
            setReport(outcome.report);
          }
        },
      }
    );
  };

  const download = async (format: 'csv' | 'xlsx') => {
    setTemplateError(null);
    try {
      saveBlob(await downloadOpeningTemplate(format), `stany-otwarcia.${format}`);
    } catch (error) {
      setTemplateError(toError(error));
    }
  };

  const issues = report?.issues ?? [];
  const canApply = Boolean(picked && report?.valid && issues.length === 0 && !apply.isPending && !validate.isPending);
  const applyError = apply.error ? toError(apply.error) : null;
  const validateError = validate.error ? toError(validate.error) : null;

  return (
    <div className='flex min-w-0 flex-col gap-5'>
      <PageHeader title={t('warehouse.openingStock.title')} subtitle={t('warehouse.openingStock.subtitle')} />

      {!canImport ? (
        <Notice tone='warning' title={t('warehouse.openingStock.noAccess.title')}>
          {t('warehouse.openingStock.noAccess.text')}
        </Notice>
      ) : (
        <>
          <Section
            title={t('warehouse.openingStock.template.title')}
            description={t('warehouse.openingStock.template.text', {
              rows: formatNumber(OPENING_MAX_ROWS),
              cell: formatNumber(OPENING_MAX_CELL),
            })}
            actions={
              <div className='flex gap-2'>
                <Button variant='outline' size='sm' onClick={() => void download('csv')}>
                  <Download aria-hidden />
                  {t('warehouse.openingStock.template.csv')}
                </Button>
                <Button variant='outline' size='sm' onClick={() => void download('xlsx')}>
                  <Download aria-hidden />
                  {t('warehouse.openingStock.template.xlsx')}
                </Button>
              </div>
            }
          >
            {templateError ? (
              <div className='flex flex-col gap-1'>
                <p role='alert' className='type-body text-destructive'>
                  {t('warehouse.openingStock.template.failed')}
                </p>
                <OperationErrorBanner error={templateError} />
              </div>
            ) : null}
            <p className='type-caption text-muted-foreground'>
              {t('warehouse.openingStock.template.columns')}
            </p>
          </Section>

          <Section
            title={t('warehouse.openingStock.file.title')}
            description={t('warehouse.openingStock.file.text')}
            actions={
              <>
                <input
                  ref={fileRef}
                  type='file'
                  accept='.csv,.xlsx'
                  className='sr-only'
                  data-testid='opening-file'
                  aria-label={t('warehouse.openingStock.file.input')}
                  onChange={event => void onFile(event)}
                />
                <Button
                  variant='outline'
                  size='sm'
                  onClick={() => fileRef.current?.click()}
                  disabled={apply.isPending}
                >
                  <Upload aria-hidden />
                  {t('warehouse.openingStock.file.choose')}
                </Button>
              </>
            }
          >
            <div className='flex flex-col gap-3'>
              {readError ? (
                <p role='alert' className='type-body text-destructive'>
                  {readError}
                </p>
              ) : null}
              {picked ? (
                <p className='flex items-center gap-2 type-body'>
                  <FileSpreadsheet aria-hidden className='size-4 text-muted-foreground' />
                  <span className='font-medium'>{picked.input.fileName}</span>
                </p>
              ) : !readError ? (
                <p className='type-body text-muted-foreground'>{t('warehouse.openingStock.file.none')}</p>
              ) : null}
              {validate.isPending ? (
                <p role='status' className='type-body text-muted-foreground'>
                  {t('warehouse.openingStock.validating')}
                </p>
              ) : null}
              {validateError ? <OperationErrorBanner error={validateError} /> : null}

              {report ? (
                <div className='flex flex-col gap-3' data-testid='opening-report'>
                  <dl className='grid grid-cols-2 gap-3 md:grid-cols-4'>
                    {(
                      [
                        ['productsToCreate', report.productsToCreate],
                        ['productsExisting', report.productsExisting],
                        ['stockLines', report.stockLines],
                        ['issues', issues.length],
                      ] as const
                    ).map(([key, value]) => (
                      <div key={key} className='flex flex-col'>
                        <dt className='type-caption text-muted-foreground'>
                          {t(`warehouse.openingStock.summary.${key}`)}
                        </dt>
                        <dd className='type-heading-3 tabular-nums'>{formatNumber(value)}</dd>
                      </div>
                    ))}
                  </dl>
                  {report.valid && issues.length === 0 ? (
                    <Notice tone='success' title={t('warehouse.openingStock.valid.title')}>
                      {t('warehouse.openingStock.valid.text')}
                    </Notice>
                  ) : (
                    <Notice tone='danger' title={t('warehouse.openingStock.invalid.title')}>
                      {t('warehouse.openingStock.invalid.text')}
                    </Notice>
                  )}
                  {issues.length > 0 ? (
                    <div className='overflow-x-auto'>
                      <table className='w-full type-body' aria-label={t('warehouse.openingStock.issues.label')}>
                        <thead>
                          <tr className='text-left type-caption text-muted-foreground'>
                            <th className='py-1 pr-3'>{t('warehouse.openingStock.issues.row')}</th>
                            <th className='py-1 pr-3'>{t('warehouse.openingStock.issues.column')}</th>
                            <th className='py-1'>{t('warehouse.openingStock.issues.message')}</th>
                          </tr>
                        </thead>
                        <tbody>
                          {issues.map((issue, index) => (
                            <tr key={`${issue.rowNo}-${issue.column}-${index}`} className='border-t border-border align-top'>
                              <td className='py-1 pr-3 font-mono tabular-nums'>
                                {issue.rowNo > 0 ? issue.rowNo : t('warehouse.openingStock.issues.file')}
                              </td>
                              <td className='py-1 pr-3 font-mono'>{issue.column ?? '—'}</td>
                              <td className='py-1'>{issue.message}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                      {report.truncated ? (
                        <p className='mt-2 type-caption text-muted-foreground'>
                          {t('warehouse.openingStock.issues.truncated')}
                        </p>
                      ) : null}
                    </div>
                  ) : null}
                </div>
              ) : null}

              {applyError ? (
                <div className='flex flex-col gap-2'>
                  <OperationErrorBanner error={applyError} />
                  {isRetryableApply(apply.error) ? (
                    <p className='type-caption text-muted-foreground'>{t('warehouse.openingStock.retryHint')}</p>
                  ) : null}
                </div>
              ) : null}
              {apply.isPending ? (
                <p role='status' className='type-body text-muted-foreground'>
                  {t('warehouse.openingStock.applying')}
                </p>
              ) : null}
            </div>
          </Section>

          <div className='flex justify-end'>
            <Button onClick={onApply} disabled={!canApply} loading={apply.isPending}>
              {apply.error && isRetryableApply(apply.error)
                ? t('warehouse.openingStock.retry')
                : t('warehouse.openingStock.apply')}
            </Button>
          </div>

          {applied ? (
            <Notice
              tone='success'
              icon={CheckCircle2}
              title={t('warehouse.openingStock.done.title', { file: applied.fileName })}
            >
              <div className='flex flex-col gap-1' data-testid='opening-done'>
                <span>
                  {t('warehouse.openingStock.done.text', {
                    products: formatNumber(applied.report.productsToCreate),
                    lines: formatNumber(applied.report.stockLines),
                  })}
                </span>
                <DocumentLinks numbers={applied.report.documentNumbers} />
              </div>
            </Notice>
          ) : null}
        </>
      )}

      <Section
        flush
        title={t('warehouse.openingStock.history.title')}
        description={t(isAdmin ? 'warehouse.openingStock.history.textAdmin' : 'warehouse.openingStock.history.text')}
      >
        {historyError ? (
          <div className='p-4'>
            <OperationErrorBanner error={historyError} />
          </div>
        ) : jobs.length === 0 ? (
          <p className='p-4 type-body text-muted-foreground'>{t('warehouse.openingStock.history.empty')}</p>
        ) : (
          <div className='overflow-x-auto'>
            <table className='w-full type-body' aria-label={t('warehouse.openingStock.history.title')}>
              <thead>
                <tr className='text-left type-caption text-muted-foreground'>
                  <th className='px-4 py-2'>{t('warehouse.openingStock.history.date')}</th>
                  <th className='px-4 py-2'>{t('warehouse.openingStock.history.file')}</th>
                  <th className='px-4 py-2'>{t('warehouse.openingStock.history.who')}</th>
                  <th className='px-4 py-2 text-right'>{t('warehouse.openingStock.history.products')}</th>
                  <th className='px-4 py-2 text-right'>{t('warehouse.openingStock.history.lines')}</th>
                  <th className='px-4 py-2'>{t('warehouse.openingStock.history.documents')}</th>
                </tr>
              </thead>
              <tbody>
                {jobs.map(job => (
                  <tr key={job.id} className='border-t border-border align-top'>
                    <td className='px-4 py-2 whitespace-nowrap'>{formatDateTime(job.createdAt)}</td>
                    <td className='px-4 py-2'>{job.fileName}</td>
                    <td className='px-4 py-2'>{userLabel(job.createdBy)}</td>
                    <td className='px-4 py-2 text-right tabular-nums'>{formatNumber(job.created)}</td>
                    <td className='px-4 py-2 text-right tabular-nums'>
                      {formatNumber(job.result?.stockLines ?? job.totalRows ?? 0)}
                    </td>
                    <td className='px-4 py-2'>
                      <DocumentLinks numbers={job.result?.documentNumbers ?? []} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Section>
    </div>
  );
}
