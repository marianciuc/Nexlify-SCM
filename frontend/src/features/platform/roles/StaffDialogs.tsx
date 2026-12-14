import { zodResolver } from '@hookform/resolvers/zod';
import { Mail, Save, Send } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useInviteStaffMutation, useUpdateStaffRolesMutation } from '@/api/platform/admin-ops-queries';
import type { PlatformRoleCode, PlatformStaffMember } from '@/api/platform/admin-ops-types';
import { FormField, FormFieldInput } from '@/components/forms/common';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Form } from '@/components/ui/form';
import { useAuth } from '@/hooks/useAuthContext';

import { operationError } from '../common/errors';

import { RoleChecklist, SodConflictAlert } from './RoleChecklist';

const roleCodes = z.enum(['ADM', 'VER', 'CAT', 'PLN', 'DSP', 'HUB', 'DRV', 'FIN', 'MOD']);

function useActorName() {
  const { user } = useAuth();
  return user ? `${user.firstName ?? ''} ${user.lastName ?? ''}`.trim() || user.email : 'system';
}

/** A server error (X1) belongs to the submitted roles: editing them again brings back the live SoD hint. */
function useResetErrorOnChange(roles: PlatformRoleCode[] | undefined, mutation: { error: unknown; reset: () => void }) {
  const key = (roles ?? []).join(',');
  const last = React.useRef(key);
  React.useEffect(() => {
    if (key !== last.current) {
      last.current = key;
      if (mutation.error) mutation.reset();
    }
  }, [key, mutation]);
}

interface DialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-731 Zaproś pracownika platformy (Figma 111:7927, X1 132:63016): e-mail, name, roles; SoD check (VER + FIN). */
export function InviteStaffDialog({ open, onOpenChange }: DialogProps) {
  const { t } = useTranslation();
  const invite = useInviteStaffMutation(useActorName());
  const schema = React.useMemo(
    () =>
      z.object({
        email: z.string().trim().min(1, t('admin.roles.inviteDialog.emailRequired')).email(t('admin.roles.inviteDialog.emailInvalid')),
        name: z.string().trim().min(1, t('admin.roles.inviteDialog.nameRequired')),
        roles: z.array(roleCodes).min(1, t('admin.roles.inviteDialog.rolesRequired')),
      }),
    [t]
  );
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { email: '', name: '', roles: [] } });
  const roles = useWatch({ control: form.control, name: 'roles' }) as PlatformRoleCode[];
  useResetErrorOnChange(roles, invite);

  React.useEffect(() => {
    if (open) {
      form.reset({ email: '', name: '', roles: [] });
      invite.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const submit = form.handleSubmit(async (values) => {
    try {
      await invite.mutateAsync({ email: values.email, name: values.name, roles: values.roles });
      toast.success(t('admin.roles.inviteDialog.sent'));
      onOpenChange(false);
    } catch {
      // shown in the dialog Alert (X1)
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.roles.inviteDialog.title')}
      description={t('admin.roles.inviteDialog.description')}
      submitLabel={
        <>
          <Send aria-hidden />
          {t('admin.roles.inviteDialog.submit')}
        </>
      }
      onSubmit={submit}
      submitting={invite.isPending}
      error={operationError(t, invite.error, 'admin.roles')}
    >
      <Form {...form}>
        <FormFieldInput
          control={form.control}
          name='email'
          type='email'
          autoComplete='off'
          label={t('admin.roles.inviteDialog.email')}
          icon={<Mail aria-hidden />}
          required
        />
        <FormFieldInput control={form.control} name='name' autoComplete='off' label={t('admin.roles.inviteDialog.name')} required />
        <FormField
          control={form.control}
          name='roles'
          label={t('admin.roles.inviteDialog.roles')}
          required
          render={({ field }) => <RoleChecklist value={field.value as PlatformRoleCode[]} onChange={field.onChange} />}
        />
        {invite.error ? null : <SodConflictAlert roles={roles} variant='invite' />}
      </Form>
    </FormDialog>
  );
}

/** DLG-732 Role pracownika (Figma 103:14371, X1 132:63203): role checkboxes with the SoD warning. */
export function StaffRolesDialog({ open, onOpenChange, member }: DialogProps & { member: PlatformStaffMember | null }) {
  const { t } = useTranslation();
  const save = useUpdateStaffRolesMutation(useActorName());
  const schema = React.useMemo(() => z.object({ roles: z.array(roleCodes).min(1, t('admin.roles.inviteDialog.rolesRequired')) }), [t]);
  type Values = z.infer<typeof schema>;
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { roles: member?.roles ?? [] } });
  const roles = useWatch({ control: form.control, name: 'roles' }) as PlatformRoleCode[];
  useResetErrorOnChange(roles, save);

  React.useEffect(() => {
    if (open) {
      form.reset({ roles: member?.roles ?? [] });
      save.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, member?.id]);

  const submit = form.handleSubmit(async (values) => {
    if (!member) return;
    try {
      await save.mutateAsync({ staffId: member.id, roles: values.roles });
      toast.success(t('admin.roles.rolesDialog.saved'));
      onOpenChange(false);
    } catch {
      // shown in the dialog Alert (X1)
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('admin.roles.rolesDialog.title')}
      description={member ? `${member.name} · ${member.email}` : undefined}
      submitLabel={
        <>
          <Save aria-hidden />
          {t('admin.roles.rolesDialog.submit')}
        </>
      }
      onSubmit={submit}
      submitting={save.isPending}
      submitDisabled={!member}
      error={operationError(t, save.error, 'admin.roles')}
    >
      <Form {...form}>
        <FormField
          control={form.control}
          name='roles'
          label={<span className='sr-only'>{t('admin.roles.columns.roles')}</span>}
          render={({ field }) => <RoleChecklist value={field.value as PlatformRoleCode[]} onChange={field.onChange} />}
        />
        {save.error ? null : <SodConflictAlert roles={roles} variant='roles' />}
      </Form>
    </FormDialog>
  );
}
