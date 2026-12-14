import { useCouriersEnabled } from '@/api/company';
import { useAccessSubject, type RoleCode } from '@/lib/access';

/** Roles of the seller endpoints of the courier API: COMPANY_ADMIN, SALES_MANAGER, WAREHOUSE_OPERATOR / SUPERVISOR, FLEET_MANAGER. */
export const COURIER_ROLES: RoleCode[] = ['OWN', 'SAL', 'WOP', 'WSV', 'FLM'];

/** May the signed-in user dispatch courier parcels: the company has the COURIERS module and the role is allowed. */
export function useCourierAccess(): boolean {
  const subject = useAccessSubject();
  const enabled = useCouriersEnabled();
  return enabled && subject.roles.some(role => COURIER_ROLES.includes(role));
}
