import { toast } from '@/components/overlays';

/**
 * Driver toasts at the top: the default bottom-right position would cover the 72 px bottom action bar
 * (thumb zone) for 4 s and swallow taps on the primary action.
 */
export const driverToast = {
  success: (title: string) => toast.success(title, { position: 'top-center' }),
  error: (title: string) => toast.error(title, { position: 'top-center' }),
};
