import { createFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';

import { RegistrationFootnote, RegistrationWizard } from '@/features/shell/registration/RegistrationWizard';
import { AuthLayout } from '@/patterns/AuthLayout';

/** SCR-005 Rejestracja firmy (PUBLIC, PF-04). */
export const Route = createFileRoute('/auth/register/')({ component: RegisterPage });

function RegisterPage() {
  const { t } = useTranslation();
  return (
    <AuthLayout title={t('auth.registration.title')} size='md' footnote={<RegistrationFootnote />}>
      <RegistrationWizard />
    </AuthLayout>
  );
}
