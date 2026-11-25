import { CircleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { sodConflict } from '@/api/platform/admin-ops-queries';
import type { PlatformRoleCode } from '@/api/platform/admin-ops-types';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Checkbox } from '@/components/ui/checkbox';

import { PLATFORM_ROLES, usePlatformRoleName } from './role-names';

interface RoleChecklistProps extends Omit<React.ComponentProps<'div'>, 'onChange'> {
  value: PlatformRoleCode[];
  onChange: (roles: PlatformRoleCode[]) => void;
  disabled?: boolean;
}

/** Role checkboxes of DLG-731 / DLG-732 (two columns at ≥ sm). Receives the FormControl aria props via Slot. */
export const RoleChecklist = React.forwardRef<HTMLDivElement, RoleChecklistProps>(function RoleChecklist(
  { value, onChange, disabled, className, ...aria },
  ref
) {
  const { t } = useTranslation();
  const roleName = usePlatformRoleName();
  const toggle = (code: PlatformRoleCode, checked: boolean) =>
    onChange(checked ? PLATFORM_ROLES.filter((r) => r === code || value.includes(r)) : value.filter((r) => r !== code));
  return (
    <div ref={ref} role='group' className={className ?? 'grid gap-x-6 gap-y-3 sm:grid-cols-2'} {...aria}>
      {PLATFORM_ROLES.map((code) => {
        const id = `role-${code}`;
        return (
          <label key={code} htmlFor={id} className='type-body flex cursor-pointer items-center gap-2.5 text-foreground'>
            <Checkbox id={id} checked={value.includes(code)} disabled={disabled} onCheckedChange={(c) => toggle(code, c === true)} />
            {t('admin.roles.roleOption', { name: roleName(code), code })}
          </label>
        );
      })}
    </div>
  );
});

/** Live separation-of-duties warning under the checkboxes (Figma DLG-731 / DLG-732 base frames). */
export function SodConflictAlert({ roles, variant }: { roles: PlatformRoleCode[]; variant: 'invite' | 'roles' }) {
  const { t } = useTranslation();
  const roleName = usePlatformRoleName();
  const conflict = sodConflict(roles);
  if (!conflict) return null;
  const [a, b] = conflict;
  return (
    <Alert tone='danger'>
      <CircleAlert aria-hidden />
      {variant === 'invite' ? (
        <>
          <AlertTitle>{t('admin.roles.inviteDialog.conflictTitle')}</AlertTitle>
          <AlertDescription>{t('admin.roles.inviteDialog.conflictDescription', { a, b })}</AlertDescription>
        </>
      ) : (
        <>
          <AlertTitle>{t('admin.roles.rolesDialog.conflictTitle')}</AlertTitle>
          <AlertDescription>{t('admin.roles.rolesDialog.conflictDescription', { a: roleName(a), b: roleName(b) })}</AlertDescription>
        </>
      )}
    </Alert>
  );
}
