import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { PlatformRoleCode } from '@/api/platform/admin-ops-types';

/** The 9 platform-operator roles in the order of DLG-731 / DLG-732. */
export const PLATFORM_ROLES: PlatformRoleCode[] = ['VER', 'FIN', 'MOD', 'CAT', 'ADM', 'PLN', 'DSP', 'HUB', 'DRV'];

export const usePlatformRoleName = () => {
  const { t } = useTranslation();
  return React.useCallback((code: PlatformRoleCode) => t(`admin.roles.roleNames.${code}`), [t]);
};
