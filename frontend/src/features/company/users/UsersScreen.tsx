import { createColumnHelper } from '@tanstack/react-table';
import { Ban, Info, KeyRound, RotateCcw, Save, Send, ShieldCheck, UserPlus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  COMPANY_WAREHOUSES,
  useEmployeesQuery,
  useInviteEmployeeMutation,
  useSetEmployeeActiveMutation,
  useUpdateEmployeeRolesMutation,
  type CompanyRole,
  type Employee,
} from '@/api/company';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { Field } from '@/components/forms';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { useAccessSubject } from '@/lib/access';
import { ListPage } from '@/patterns';

import { CheckRow, companyError } from '../common';


/** Roles offered in the dialogs (OWNER is a registry fact, not assignable). */
const INVITE_ROLES: CompanyRole[] = ['BUYER', 'FINANCE', 'SALES', 'WAREHOUSE_OPERATOR', 'WAREHOUSE_SUPERVISOR'];
const EDIT_ROLES: CompanyRole[] = ['COMPANY_ADMIN', 'BUYER', 'FINANCE', 'SALES', 'WAREHOUSE_OPERATOR', 'WAREHOUSE_SUPERVISOR'];
/** Partner fleet roles (WS-6): offered only to a company with the CARRY capability (the TRANSPORT module) that is not the platform. */
const FLEET_ROLES: CompanyRole[] = ['FLEET_MANAGER', 'FLEET_DRIVER'];

function useAssignableRoles(base: CompanyRole[]): CompanyRole[] {
  const { capabilities } = useAccessSubject();
  const fleet = !!capabilities?.includes('CARRY') && !capabilities.includes('PLATFORM');
  return React.useMemo(() => (fleet ? [...base, ...FLEET_ROLES] : base), [base, fleet]);
}

const isWarehouseRole = (role: CompanyRole) => role === 'WAREHOUSE_OPERATOR' || role === 'WAREHOUSE_SUPERVISOR';

const column = createColumnHelper<Employee>();

/** SCR-804 Pracownicy (`/company/users`, OWN) with DLG-804 / DLG-805 / DLG-806. */
export function UsersScreen() {
  const { t } = useTranslation();
  const query = useEmployeesQuery();
  const inviteDialog = useUrlDialog('DLG-804');
  const rolesDialog = useUrlDialog('DLG-805');
  const deactivateDialog = useUrlDialog('DLG-806');
  const reactivate = useSetEmployeeActiveMutation();
  const [targetId, setTargetId] = React.useState<string | null>(null);
  const employees = React.useMemo(() => query.data ?? [], [query.data]);

  // Deep links (`?dialog=DLG-805`) open on the subject of the Figma frame: the admin for roles, the invitee for deactivation.
  const target =
    employees.find((e) => e.id === targetId) ??
    (deactivateDialog.open ? employees.find((e) => e.status === 'INVITED') : undefined) ??
    employees.find((e) => e.status !== 'DEACTIVATED');

  const { mutate: setActive } = reactivate;
  const columns = React.useMemo<DataTableColumn<Employee>[]>(
    () => [
      column.accessor('name', {
        header: t('company.users.columns.employee'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '200px', mobile: 'title' },
      }),
      column.accessor('email', {
        header: t('company.users.columns.email'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '250px', mobile: 'subtitle' },
      }),
      column.accessor('roles', {
        header: t('company.users.columns.roles'),
        cell: (info) => <TextCell className='whitespace-normal'>{(info.getValue() as CompanyRole[]).map((role) => t(`company.users.role.${role}`)).join(', ')}</TextCell>,
        enableSorting: false,
      }),
      column.accessor('status', {
        header: t('company.users.columns.status'),
        cell: (info) => {
          const employee = info.row.original;
          const label = t(`status.employee.${employee.status}`, { context: employee.form === 'f' ? 'f' : undefined });
          return (
            <StatusChip
              machine='employee'
              status={employee.status}
              data-status={employee.status}
              label={
                employee.status === 'INVITED' && employee.inviteExpiresInHours
                  ? t('status.employee.INVITED_hours', { label, hours: employee.inviteExpiresInHours })
                  : label
              }
            />
          );
        },
        enableSorting: false,
        meta: { type: 'status', width: '190px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => {
          const employee = info.row.original;
          return (
            <ActionsCell
              actions={
                employee.status === 'DEACTIVATED'
                  ? [
                      {
                        label: t('company.users.actions.reactivate'),
                        icon: RotateCcw,
                        onSelect: () => setActive({ employeeId: employee.id, active: true }, { onSuccess: () => toast.success(t('company.users.reactivated')) }),
                      },
                    ]
                  : [
                      {
                        label: t('company.users.actions.roles'),
                        icon: KeyRound,
                        onSelect: () => {
                          setTargetId(employee.id);
                          rolesDialog.openDialog();
                        },
                      },
                      {
                        label: t('company.users.actions.deactivate'),
                        icon: Ban,
                        destructive: true,
                        separated: true,
                        onSelect: () => {
                          setTargetId(employee.id);
                          deactivateDialog.openDialog();
                        },
                      },
                    ]
              }
            />
          );
        },
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [deactivateDialog, rolesDialog, setActive, t]
  );

  const empty = query.isSuccess && employees.length === 0;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <ListPage
        header={{
          title: t('company.users.title'),
          subtitle: t('company.users.subtitle'),
          actions: (
            <Button onClick={inviteDialog.openDialog}>
              <UserPlus aria-hidden />
              {t('company.users.invite')}
            </Button>
          ),
        }}
        table={{
          label: t('company.users.tableLabel'),
          columns,
          data: employees,
          getRowId: (row) => row.id,
          loading: query.isLoading,
          loadingRows: 4,
          error: query.isError ? { title: t('company.users.loadError'), onRetry: () => void query.refetch() } : null,
          empty: <EmptyState size='page' title={t('company.users.emptyTitle')} />,
        }}
      />
      {empty || query.isError || query.isLoading ? null : <InfoNote icon={ShieldCheck}>{t('company.users.footnote')}</InfoNote>}
      <InviteDialog open={inviteDialog.open} onOpenChange={inviteDialog.onOpenChange} />
      {target ? (
        <>
          <RolesDialog open={rolesDialog.open} onOpenChange={rolesDialog.onOpenChange} employee={target} />
          <DeactivateDialog open={deactivateDialog.open} onOpenChange={deactivateDialog.onOpenChange} employee={target} />
        </>
      ) : null}
    </div>
  );
}

function roleLabel(t: ReturnType<typeof useTranslation>['t'], role: CompanyRole): string {
  return `${t(`company.users.role.${role}`)} — ${t(`company.users.roleHint.${role}`)}`;
}

/** DLG-804 Zaproś pracownika. */
function InviteDialog({ open, onOpenChange }: { open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const invite = useInviteEmployeeMutation();
  const inviteRoles = useAssignableRoles(INVITE_ROLES);
  const [email, setEmail] = React.useState('');
  const [name, setName] = React.useState('');
  const [roles, setRoles] = React.useState<CompanyRole[]>(['BUYER']);
  const [warehouseId, setWarehouseId] = React.useState('');
  const [errors, setErrors] = React.useState<{ email?: string; roles?: string; warehouse?: string }>({});
  const { reset } = invite;

  React.useEffect(() => {
    if (open) {
      setEmail('');
      setName('');
      setRoles(['BUYER']);
      setWarehouseId('');
      setErrors({});
      reset();
    }
  }, [open, reset]);

  const needsWarehouse = roles.some(isWarehouseRole);
  const toggle = (role: CompanyRole, checked: boolean) => {
    setRoles((prev) => (checked ? [...prev, role] : prev.filter((r) => r !== role)));
    setErrors((prev) => ({ ...prev, roles: undefined }));
    if (invite.isError) reset();
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.users.inviteDialog.title')}
      description={t('company.users.inviteDialog.description')}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('company.users.inviteDialog.submit')}
        </>
      }
      submitting={invite.isPending}
      error={companyError(t, invite.error)}
      onSubmit={() => {
        const next = {
          email: /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim()) ? undefined : t('company.users.inviteDialog.validation.email'),
          roles: roles.length ? undefined : t('company.users.inviteDialog.validation.roles'),
          warehouse: needsWarehouse && !warehouseId ? t('company.users.inviteDialog.validation.warehouse') : undefined,
        };
        setErrors(next);
        if (next.email || next.roles || next.warehouse) return;
        invite.mutate(
          { email, name, roles: inviteRoles.filter((r) => roles.includes(r)), warehouseId: needsWarehouse ? warehouseId : null },
          {
            onSuccess: () => {
              toast.success(t('company.users.inviteDialog.sent'));
              onOpenChange(false);
            },
          }
        );
      }}
    >
      <Field label={t('company.users.inviteDialog.email')} required error={errors.email}>
        <Input
          type='email'
          value={email}
          autoComplete='off'
          onChange={(e) => {
            setEmail(e.target.value);
            setErrors((prev) => ({ ...prev, email: undefined }));
            if (invite.isError) reset();
          }}
        />
      </Field>
      <Field label={t('company.users.inviteDialog.name')}>
        <Input value={name} autoComplete='off' onChange={(e) => setName(e.target.value)} />
      </Field>
      <fieldset className='grid gap-3'>
        <legend className='mb-3 type-heading-3 text-foreground'>{t('company.users.inviteDialog.roles')}</legend>
        {inviteRoles.map((role) => (
          <CheckRow key={role} checked={roles.includes(role)} onCheckedChange={(checked) => toggle(role, checked)} label={roleLabel(t, role)} />
        ))}
        {errors.roles ? (
          <p role='alert' className='type-caption text-destructive'>
            {errors.roles}
          </p>
        ) : null}
      </fieldset>
      {needsWarehouse ? (
        <Field label={t('company.users.inviteDialog.warehouse')} required error={errors.warehouse}>
          <Select
            value={warehouseId}
            onValueChange={(value) => {
              setWarehouseId(value);
              setErrors((prev) => ({ ...prev, warehouse: undefined }));
            }}
          >
            <SelectTrigger className='w-full sm:w-72'>
              <SelectValue placeholder={t('company.users.inviteDialog.warehousePlaceholder')} />
            </SelectTrigger>
            <SelectContent>
              {COMPANY_WAREHOUSES.map((w) => (
                <SelectItem key={w.id} value={w.id}>
                  {w.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
      ) : null}
    </FormDialog>
  );
}

/** DLG-805 Role pracownika (409 LAST_ADMIN). */
function RolesDialog({ open, onOpenChange, employee }: { open: boolean; onOpenChange: (open: boolean) => void; employee: Employee }) {
  const { t } = useTranslation();
  const update = useUpdateEmployeeRolesMutation();
  const editRoles = useAssignableRoles(EDIT_ROLES);
  const [roles, setRoles] = React.useState<CompanyRole[]>(employee.roles);
  const [invalid, setInvalid] = React.useState(false);
  const { reset } = update;

  React.useEffect(() => {
    if (open) {
      setRoles(employee.roles);
      setInvalid(false);
      reset();
    }
  }, [open, employee, reset]);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.users.rolesDialog.title')}
      description={`${employee.name} · ${employee.email}`}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('company.users.rolesDialog.submit')}
        </>
      }
      submitting={update.isPending}
      error={companyError(t, update.error)}
      onSubmit={() => {
        const assignable = editRoles.filter((r) => roles.includes(r));
        if (assignable.length === 0 && !roles.includes('OWNER')) {
          setInvalid(true);
          return;
        }
        // OWNER is kept as is: it comes from the registry, not from this dialog.
        update.mutate(
          { employeeId: employee.id, roles: [...roles.filter((r) => r === 'OWNER'), ...assignable] },
          {
            onSuccess: () => {
              toast.success(t('company.users.rolesDialog.saved'));
              onOpenChange(false);
            },
          }
        );
      }}
    >
      <fieldset className='grid gap-3'>
        <legend className='sr-only'>{t('company.users.inviteDialog.roles')}</legend>
        {editRoles.map((role) => (
          <CheckRow
            key={role}
            checked={roles.includes(role)}
            onCheckedChange={(checked) => {
              setRoles((prev) => (checked ? [...prev, role] : prev.filter((r) => r !== role)));
              setInvalid(false);
              if (update.isError) reset();
            }}
            label={
              <>
                {roleLabel(t, role)}
                {role === 'FINANCE' ? (
                  <span role='img' aria-label={t('company.users.financeBadge')} title={t('company.users.financeBadge')} className='ml-1'>
                    💰
                  </span>
                ) : null}
              </>
            }
          />
        ))}
        {invalid ? (
          <p role='alert' className='type-caption text-destructive'>
            {t('company.users.rolesDialog.validation')}
          </p>
        ) : null}
      </fieldset>
    </FormDialog>
  );
}

/** DLG-806 Dezaktywuj pracownika (409 LAST_ADMIN). */
function DeactivateDialog({ open, onOpenChange, employee }: { open: boolean; onOpenChange: (open: boolean) => void; employee: Employee }) {
  const { t } = useTranslation();
  const deactivate = useSetEmployeeActiveMutation();
  const { reset } = deactivate;

  React.useEffect(() => {
    if (open) reset();
  }, [open, reset]);

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('company.users.deactivateDialog.title')}
      description={`${employee.name} · ${employee.email}`}
      destructive
      submitLabel={
        <>
          <Ban aria-hidden />
          {t('company.users.deactivateDialog.submit')}
        </>
      }
      submitting={deactivate.isPending}
      error={companyError(t, deactivate.error)}
      onSubmit={() =>
        deactivate.mutate(
          { employeeId: employee.id, active: false },
          {
            onSuccess: () => {
              toast.success(t('company.users.deactivateDialog.done'));
              onOpenChange(false);
            },
          }
        )
      }
    >
      <KeyValueList
        items={[
          ...(employee.status === 'INVITED'
            ? [{ id: 'invitation', label: t('company.users.deactivateDialog.invitation'), value: t('company.users.deactivateDialog.invitationValue') }]
            : []),
          {
            id: 'sessions',
            label: t('company.users.deactivateDialog.sessions'),
            value: employee.activeSessions > 0 ? t('company.users.deactivateDialog.sessionsNote', { count: employee.activeSessions }) : '0',
          },
          { id: 'carts', label: t('company.users.deactivateDialog.carts'), value: String(employee.openCarts) },
        ]}
      />
      <InfoNote icon={Info}>{t('company.users.deactivateDialog.note')}</InfoNote>
    </FormDialog>
  );
}
