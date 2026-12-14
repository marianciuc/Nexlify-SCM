import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Check, Mail, UserCog, UserPlus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePlatformStaffQuery } from '@/api/platform/admin-ops-queries';
import type { PlatformStaffMember } from '@/api/platform/admin-ops-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { ListPage } from '@/patterns';

import { PLATFORM_ROLES, usePlatformRoleName } from './role-names';
import { InviteStaffDialog, StaffRolesDialog } from './StaffDialogs';

export interface RolesSearch {
  dialog?: string;
  staff?: string;
}

const column = createColumnHelper<PlatformStaffMember>();

/**
 * SCR-731 Role platformy (Figma 103:14078): platform staff with roles and the SoD note; DLG-731 via
 * `?dialog=DLG-731`, DLG-732 via `?dialog=DLG-732&staff=<id>` (84 SCR-731.01 / .02).
 */
export function PlatformRolesScreen({ search }: { search: RolesSearch }) {
  const { t } = useTranslation();
  const navigate = useNavigate({ from: '/admin/roles' });
  const query = usePlatformStaffQuery();
  const roleName = usePlatformRoleName();
  const inviteDialog = useUrlDialog('DLG-731');
  const staff = React.useMemo(() => query.data ?? [], [query.data]);
  const rolesMember = search.dialog === 'DLG-732' ? (staff.find((s) => s.id === search.staff) ?? null) : null;

  const openRoles = React.useCallback(
    (member: PlatformStaffMember) => void navigate({ search: (prev: RolesSearch) => ({ ...prev, dialog: 'DLG-732', staff: member.id }), resetScroll: false }),
    [navigate]
  );
  const closeRoles = (open: boolean) => {
    if (!open) void navigate({ search: (prev: RolesSearch) => ({ ...prev, dialog: undefined, staff: undefined }), replace: true, resetScroll: false });
  };

  const columns = React.useMemo<DataTableColumn<PlatformStaffMember>[]>(
    () => [
      column.accessor('name', {
        header: t('admin.roles.columns.name'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '200px', mobile: 'title', label: t('admin.roles.columns.name') },
      }),
      column.accessor('email', {
        header: t('admin.roles.columns.email'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '230px', mobile: 'subtitle', label: t('admin.roles.columns.email') },
      }),
      column.display({
        id: 'roles',
        header: t('admin.roles.columns.roles'),
        cell: (info) => (
          <TextCell className='whitespace-normal'>
            {PLATFORM_ROLES.filter((r) => info.row.original.roles.includes(r))
              .map(roleName)
              .join(', ')}
          </TextCell>
        ),
        enableSorting: false,
        meta: { label: t('admin.roles.columns.roles') },
      }),
      column.accessor('status', {
        header: t('admin.roles.columns.status'),
        cell: (info) => {
          const m = info.row.original;
          const active = m.status === 'ACTIVE';
          return (
            <StatusCell>
              <StatusChip
                tone={active ? 'success' : 'info'}
                icon={active ? Check : Mail}
                label={t(`admin.roles.status.${m.status}_${m.gender}`)}
              />
            </StatusCell>
          );
        },
        enableSorting: false,
        meta: { type: 'status', width: '128px', mobile: 'trailing', label: t('admin.roles.columns.status') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => <ActionsCell actions={[{ label: t('admin.roles.changeRoles'), icon: UserCog, onSelect: () => openRoles(info.row.original) }]} />,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openRoles, roleName, t]
  );

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <ListPage
        header={{
          title: t('admin.roles.title'),
          subtitle: t('admin.roles.subtitle'),
          actions: (
            <Button onClick={inviteDialog.openDialog}>
              <UserPlus aria-hidden />
              {t('admin.roles.invite')}
            </Button>
          ),
        }}
        table={{
          label: t('admin.roles.tableLabel'),
          columns,
          data: staff,
          getRowId: (row) => row.id,
          loading: query.isLoading,
          error: query.isError ? { title: t('admin.roles.loadError'), onRetry: () => void query.refetch() } : null,
          empty: <EmptyState size='inline' title={t('admin.roles.emptyTitle')} />,
        }}
      />
      <Notice align='center' tone='info' title={t('admin.roles.sod.title')} description={t('admin.roles.sod.description')} />
      <InviteStaffDialog open={inviteDialog.open} onOpenChange={inviteDialog.onOpenChange} />
      <StaffRolesDialog open={search.dialog === 'DLG-732' && Boolean(rolesMember)} onOpenChange={closeRoles} member={rolesMember} />
    </div>
  );
}
