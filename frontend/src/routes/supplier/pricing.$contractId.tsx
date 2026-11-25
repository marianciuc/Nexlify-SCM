import { createFileRoute, redirect } from '@tanstack/react-router';

/** Legacy contract URL — SCR-216 Umowa lives at `/supplier/pricing/contracts/$contractId` (vault 82). */
export const Route = createFileRoute('/supplier/pricing/$contractId')({
  beforeLoad: ({ params }) => {
    throw redirect({
      to: '/supplier/pricing/contracts/$contractId',
      params: { contractId: params.contractId },
      search: {},
      replace: true,
    });
  },
});
