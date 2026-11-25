import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  CircleCheck,
  FileText,
  Gavel,
  History,
  Lock,
  LockOpen,
  RefreshCw,
  ShieldCheck,
  ShoppingCart,
  CircleX,
  Shield,
  type LucideIcon,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { isReverificationDueSoon, useCompanyQuery } from '@/api/platform/companies-queries';
import type {
  CompanyKybEvent,
  CompanyStaffMember,
  PlatformCompany,
} from '@/api/platform/companies-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { TextCell } from '@/components/data/DataTableCells';
import { IconList, IconListItem } from '@/components/data/IconList';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { useCan } from '@/lib/access';
import { EMPTY_VALUE, formatDate, formatDateTime, formatNip, formatNumber } from '@/lib/format';
import { DetailPage } from '@/patterns';

import { BlockCompanyDialog } from './BlockCompanyDialog';
import { CompanyKybChip } from './company-ui';

const column = createColumnHelper<CompanyStaffMember>();

const EVENT_ICON: Record<CompanyKybEvent['kind'], LucideIcon> = {
  SUBMITTED: FileText,
  VERIFIED: CircleCheck,
  REVERIFICATION_REQUIRED: RefreshCw,
  BLOCKED: Lock,
  UNBLOCKED: LockOpen,
  REJECTED: CircleX,
};

function KybHistoryItem({ event }: { event: CompanyKybEvent }) {
  const { t } = useTranslation();
  const title =
    event.kind === 'VERIFIED' && event.capabilities?.length
      ? `${t('admin.companies.history.VERIFIED')} · ${event.capabilities.join(' · ')}`
      : t(`admin.companies.history.${event.kind}`);
  const description =
    event.kind === 'REVERIFICATION_REQUIRED' && event.dueAt
      ? t('admin.companies.history.due', { date: formatDate(event.dueAt) })
      : [formatDate(event.at), event.by].filter(Boolean).join(' · ');
  const trailing =
    event.kind === 'REVERIFICATION_REQUIRED' ? (
      event.open ? (
        <StatusChip tone='warning' icon={RefreshCw} label={t('admin.companies.history.open')} />
      ) : (
        <StatusChip tone='success' label={t('admin.companies.history.closed')} />
      )
    ) : event.kind === 'VERIFIED' ? (
      <StatusChip tone='success' label={t('admin.companies.history.ok')} />
    ) : event.kind === 'BLOCKED' ? (
      <StatusChip tone='danger' icon={Lock} label={t('admin.companies.history.blockChip')} />
    ) : null;
  return <IconListItem icon={EVENT_ICON[event.kind]} title={title} description={description} trailing={trailing} />;
}

/** SCR-722 Firma — szczegóły (Figma 111:7264; S1 BLOCKED 132:60999, S2 REVERIFICATION_DUE 132:61200) + DLG-714. */
export function CompanyDetailScreen({ companyId }: { companyId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useCompanyQuery(companyId);
  const blockDialog = useUrlDialog('DLG-714');
  const canBlock = useCan('company.block');
  const company = query.data;
  useCrumbLabel(company?.name);

  const staffColumns = React.useMemo<DataTableColumn<CompanyStaffMember>[]>(
    () => [
      column.accessor('name', {
        header: t('admin.companies.staff.person'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor('role', {
        header: t('admin.companies.staff.role'),
        cell: (info) => <TextCell>{t(`admin.companies.staffRole.${info.getValue()}`, { defaultValue: info.getValue() })}</TextCell>,
        enableSorting: false,
        meta: { width: '200px', mobile: 'subtitle' },
      }),
      column.accessor('lastLoginAt', {
        header: t('admin.companies.staff.lastLogin'),
        cell: (info) => <TextCell className='tabular-nums'>{info.getValue() ? formatDateTime(info.getValue()!) : EMPTY_VALUE}</TextCell>,
        enableSorting: false,
        meta: { width: '180px', mobile: 'trailing' },
      }),
    ],
    [t]
  );

  const back = (
    <BackLink to='/admin/companies' variant='ghost'>{t('admin.companies.detail.back')}</BackLink>
  );

  if (!company) {
    const notFound = query.isError && isApiError(query.error) && query.error.status === 404;
    const state = notFound
      ? ({
          type: 'notFound',
          title: t('admin.companies.detail.notFoundTitle'),
          description: t('admin.companies.detail.notFoundDescription', { id: companyId }),
          onBack: () => void navigate({ to: '/admin/companies' }),
        } as const)
      : query.isError
        ? ({
            type: 'error',
            title: t('admin.companies.detail.loadError'),
            correlationId: isApiError(query.error) ? query.error.correlationId : null,
            onRetry: () => void query.refetch(),
          } as const)
        : ({ type: 'loading' } as const);
    return (
      <DetailPage header={{ title: notFound ? companyId : t('admin.companies.title'), eyebrow: back }} state={state}>
        {null}
      </DetailPage>
    );
  }

  const blocked = Boolean(company.block);
  const reverifyBanner = !blocked && company.kybStatus === 'REVERIFICATION_DUE' && company.reverifyAt && isReverificationDueSoon(company);

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: company.name,
          status: <CompanyKybChip company={company} size='md' withDue />,
          meta: [`NIP ${formatNip(company.nip)}`, company.krs ? `KRS ${company.krs}` : null, company.city].filter(Boolean).join(' · '),
          actions: (
            <>
              {company.kybCaseId ? (
                <Link to='/admin/verification/$caseId' params={{ caseId: company.kybCaseId }} search={{}} className={buttonVariants({ variant: 'outline' })}>
                  <History aria-hidden />
                  {t('admin.companies.detail.kybHistory')}
                </Link>
              ) : (
                <Link to='/admin/verification' search={{ q: company.name }} className={buttonVariants({ variant: 'outline' })}>
                  <History aria-hidden />
                  {t('admin.companies.detail.kybHistory')}
                </Link>
              )}
              {canBlock ? (
                <Button variant='outline' onClick={blockDialog.openDialog}>
                  {blocked ? <LockOpen aria-hidden /> : <Lock aria-hidden />}
                  {blocked ? t('admin.companies.detail.unblock') : t('admin.companies.detail.block')}
                </Button>
              ) : null}
            </>
          ),
        }}
        above={
          <>
            {blocked ? (
              <Notice align='center'
                tone='warning'
                title={t('admin.companies.detail.blockedTitle')}
                description={t('admin.companies.detail.blockedDescription', { date: formatDate(company.block!.blockedAt) })}
              />
            ) : reverifyBanner ? (
              <Notice align='center'
                tone='warning'
                title={t('admin.companies.detail.reverifyTitle')}
                description={t('admin.companies.detail.reverifyDescription', { date: formatDate(company.reverifyAt!) })}
              />
            ) : null}
            <CompanyKpis company={company} />
          </>
        }
        aside={
          <Section title={t('admin.companies.detail.historyTitle')}>
            <IconList label={t('admin.companies.detail.historyTitle')}>
              {company.kybHistory.map((event) => (
                <KybHistoryItem key={event.id} event={event} />
              ))}
            </IconList>
          </Section>
        }
        asideLabel={t('admin.companies.detail.historyTitle')}
      >
        <section aria-labelledby='company-staff' className='flex min-w-0 flex-col gap-3'>
          <h2 id='company-staff' className='type-heading-3'>
            {t('admin.companies.detail.staffTitle')}
          </h2>
          <DataTable
            label={t('admin.companies.detail.staffTitle')}
            columns={staffColumns}
            data={company.staff}
            getRowId={(r) => r.id}
            empty={<p className='type-body p-4 text-muted-foreground'>{t('admin.companies.detail.staffEmpty')}</p>}
          />
        </section>
      </DetailPage>
      <BlockCompanyDialog
        company={{ id: company.id, name: company.name, nip: company.nip, blocked }}
        open={blockDialog.open && canBlock}
        onOpenChange={blockDialog.onOpenChange}
      />
    </>
  );
}

function CompanyKpis({ company }: { company: PlatformCompany }) {
  const { t } = useTranslation();
  return (
    <KpiGrid label={t('admin.companies.detail.kpiLabel')}>
      <KpiCard
        label={t('admin.companies.kpi.buyerTier')}
        icon={Shield}
        value={company.buyerTier ?? EMPTY_VALUE}
        comparison={company.buyerScore === null ? t('admin.companies.kpi.noScore') : t('admin.companies.kpi.score', { score: company.buyerScore })}
      />
      <KpiCard
        label={t('admin.companies.kpi.kyb')}
        icon={ShieldCheck}
        value={company.kybRisk}
        comparison={company.kybCheckedAt ? t('admin.companies.kpi.kybChecked', { date: formatDate(company.kybCheckedAt) }) : t('admin.companies.kpi.kybNever')}
      />
      <KpiCard
        label={t('admin.companies.kpi.orders')}
        icon={ShoppingCart}
        value={formatNumber(company.orders90d)}
        comparison={t('admin.companies.kpi.ordersInReview', { count: company.ordersInReview })}
      />
      <KpiCard
        label={t('admin.companies.kpi.disputes')}
        icon={Gavel}
        value={formatNumber(company.disputesTotal)}
        comparison={
          company.disputesOpen > 0
            ? t('admin.companies.kpi.disputesOpen', { count: company.disputesOpen })
            : company.disputesTotal > 0
              ? t('admin.companies.kpi.disputesResolved')
              : t('admin.companies.kpi.disputesNone')
        }
      />
    </KpiGrid>
  );
}
