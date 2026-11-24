import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

import { fixtureResponse } from '@/api/fixture-store';
import { queryKeys } from '@/api/query-keys';
import { useNotificationStore } from '@/service/websocket/notification-store';

import { kybFixtures, tenantsFixtures } from './fixtures';
import type { KycApplication, KycDocument, ReviewKycInput, SubmitKycInput, TenantRecord } from './types';

// TODO(api): users / KYB endpoints (users service, note 37) are not implemented yet — fixtures only.

const nowStamp = () => new Date().toISOString().replace('T', ' ').substring(0, 16);

export function useKycApplicationsQuery() {
    return useQuery<KycApplication[]>({
        queryKey: queryKeys.users.kybApplications(),
        queryFn: () => fixtureResponse(() => kybFixtures.all()),
        staleTime: 30 * 1000,
    });
}

export function useTenantListQuery() {
    return useQuery<TenantRecord[]>({
        queryKey: queryKeys.users.tenants(),
        queryFn: () => fixtureResponse(() => tenantsFixtures.all()),
        staleTime: 30 * 1000,
    });
}

export function useTenantDetailQuery(tenantId: string) {
    const tenantsQuery = useTenantListQuery();
    const kycQuery = useKycApplicationsQuery();

    const tenant = tenantsQuery.data?.find((t) => t.id === tenantId);
    const kycApplication = kycQuery.data?.find(
        (app) => app.tenantId === tenantId || (tenant && app.nip === tenant.nip),
    );

    return {
        tenant,
        kycApplication,
        isLoading: tenantsQuery.isLoading || kycQuery.isLoading,
        isError: tenantsQuery.isError || kycQuery.isError,
    };
}

async function invalidateUsers(queryClient: ReturnType<typeof useQueryClient>) {
    await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.users.kybApplications() }),
        queryClient.invalidateQueries({ queryKey: queryKeys.users.tenants() }),
    ]);
}

export function useSubmitKycMutation() {
    const queryClient = useQueryClient();

    return useMutation({
        mutationFn: async (input: SubmitKycInput) =>
            fixtureResponse(() => {
                const appId = `kyc-${Date.now().toString(36)}`;
                const tenantId = input.tenantId || `ten-${Date.now().toString(36)}`;
                const documents: KycDocument[] = (input.documents ?? []).map((d, idx) => ({
                    id: `doc-${Date.now()}-${idx}`,
                    name: d.name,
                    type: d.type,
                    fileName: d.fileName,
                    fileSize: d.fileSize,
                    uploadedAt: nowStamp(),
                }));
                const nip = input.nip.replace(/\D/g, '');
                const application: KycApplication = {
                    id: appId,
                    tenantId,
                    companyName: input.companyName,
                    nip,
                    krs: input.krs,
                    regon: input.regon,
                    iban: input.iban,
                    role: input.role,
                    contactEmail: input.contactEmail,
                    contactPhone: input.contactPhone,
                    address: input.address,
                    submittedDate: nowStamp(),
                    status: 'PENDING_AUDIT',
                    regonChecked: true,
                    whiteListVatChecked: true,
                    whiteListAccountMatch: true,
                    viesEuChecked: true,
                    sanctionListCleared: true,
                    requestedCreditLimitPln: input.requestedCreditLimitPln,
                    documents,
                };
                kybFixtures.upsert(application, (a) => a.id);

                const existing = tenantsFixtures.find((t) => t.id === tenantId || t.nip === nip);
                const tenantPatch = {
                    name: application.companyName,
                    nip,
                    krs: application.krs,
                    regon: application.regon,
                    iban: application.iban,
                    role: application.role,
                    kycStatus: 'PENDING_AUDIT' as const,
                    kycApplicationId: application.id,
                };
                if (existing) {
                    tenantsFixtures.update((t) => t.id === existing.id, (t) => ({ ...t, ...tenantPatch }));
                } else {
                    tenantsFixtures.upsert(
                        {
                            id: tenantId,
                            ...tenantPatch,
                            tradeCreditLimitPln: 0,
                            creditUsedPln: 0,
                            paymentTerms: 'NET_30',
                            joinedDate: new Date().toISOString().split('T')[0]!,
                        },
                        (t) => t.id,
                    );
                }
                return application;
            }),
        onSuccess: async (application) => {
            await invalidateUsers(queryClient);
            useNotificationStore.getState().addNotification({
                title: 'Новая заявка на верификацию KYC',
                message: `Организация ${application.companyName} (NIP ${application.nip}) подала досье на комплаенс-проверку и Biała Lista VAT.`,
                type: 'ALERT',
                referenceId: application.id,
            });
            toast.success(`Регистрационное досье ${application.companyName} отправлено на верификацию!`);
        },
    });
}

export function useReviewKycMutation() {
    const queryClient = useQueryClient();

    return useMutation({
        mutationFn: async (input: ReviewKycInput) =>
            fixtureResponse(() => {
                const approve = input.action === 'APPROVE';
                const reviewed = kybFixtures.update(
                    (app) => app.id === input.applicationId,
                    (app) => ({
                        ...app,
                        status: approve ? 'APPROVED' : 'REJECTED',
                        approvedCreditLimitPln: approve
                            ? (input.approvedCreditLimitPln ?? app.requestedCreditLimitPln ?? 0)
                            : 0,
                        paymentTerms: approve ? (input.paymentTerms ?? 'NET_30') : 'PREPAYMENT',
                        rejectionReason: approve ? undefined : input.rejectionReason,
                        notes: input.notes ?? app.notes,
                    }),
                );
                if (reviewed) {
                    tenantsFixtures.update(
                        (t) => t.id === reviewed.tenantId || t.nip === reviewed.nip,
                        (t) => ({
                            ...t,
                            kycStatus: approve ? 'VERIFIED' : 'REJECTED',
                            tradeCreditLimitPln: approve ? (reviewed.approvedCreditLimitPln ?? t.tradeCreditLimitPln) : 0,
                            paymentTerms: approve ? (reviewed.paymentTerms ?? t.paymentTerms) : 'PREPAYMENT',
                        }),
                    );
                }
                return { input, reviewed };
            }),
        onSuccess: async ({ input, reviewed }) => {
            await invalidateUsers(queryClient);
            if (!reviewed) return;
            if (input.action === 'APPROVE') {
                useNotificationStore.getState().addNotification({
                    title: 'KYC & Biała Lista: Верификация подтверждена',
                    message: `Организация ${reviewed.companyName} верифицирована. Активирован торговый кредит ${(reviewed.approvedCreditLimitPln || 0).toLocaleString()} PLN (${reviewed.paymentTerms || 'Net 30'}).`,
                    type: 'ALERT',
                    referenceId: reviewed.id,
                });
                toast.success(`Организация ${reviewed.companyName} успешно верифицирована! Торговый кредит активирован.`);
            } else {
                useNotificationStore.getState().addNotification({
                    title: 'KYC: Заявка отклонена комплаенсом',
                    message: `Заявка ${reviewed.companyName} отклонена. Причина: ${input.rejectionReason || input.notes || 'Несоответствие критериям реестра'}`,
                    type: 'ALERT',
                    referenceId: reviewed.id,
                });
                toast.error(`Регистрация организации ${reviewed.companyName} отклонена.`);
            }
        },
    });
}

export function useUpdateTenantCreditMutation() {
    const queryClient = useQueryClient();

    return useMutation({
        mutationFn: async (input: { tenantId: string; tradeCreditLimitPln: number; paymentTerms: string }) =>
            fixtureResponse(() =>
                tenantsFixtures.update(
                    (t) => t.id === input.tenantId,
                    (t) => ({ ...t, tradeCreditLimitPln: input.tradeCreditLimitPln, paymentTerms: input.paymentTerms }),
                ),
            ),
        onSuccess: async () => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.users.tenants() });
            toast.success('Параметры кредитной линии и условий оплаты обновлены!');
        },
    });
}
