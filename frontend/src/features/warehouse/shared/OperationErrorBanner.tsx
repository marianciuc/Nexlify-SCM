import { CircleAlert } from 'lucide-react';

import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';

import type { WarehouseErrorText } from './errors';

/** Full-width danger banner under the page header for the last failed operation (X states of 82). */
export function OperationErrorBanner({ error }: { error: WarehouseErrorText | null }) {
  if (!error) return null;
  return (
    <Alert tone='danger' layout='banner' data-error-code={error.code}>
      <CircleAlert aria-hidden />
      <AlertTitle>{error.title}</AlertTitle>
      <AlertDescription>{error.description}</AlertDescription>
    </Alert>
  );
}
