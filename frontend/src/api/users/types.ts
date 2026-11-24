export interface KycDocument {
    id: string;
    name: string;
    type: 'KRS_EXTRACT' | 'VAT_WHITE_LIST' | 'TRANSPORT_LICENSE' | 'BANK_CONFIRMATION' | 'ISO_CERTIFICATE';
    fileName: string;
    fileSize: string;
    uploadedAt: string;
}

export interface KycApplication {
    id: string;
    tenantId: string;
    companyName: string;
    nip: string;
    krs: string;
    regon: string;
    iban: string;
    role: 'BUYER' | 'SUPPLIER' | 'LOGISTICS_CARRIER';
    contactEmail: string;
    contactPhone: string;
    address: string;
    submittedDate: string;
    status: 'PENDING_AUDIT' | 'APPROVED' | 'REJECTED';
    rejectionReason?: string;

    // Polish / EU Registry Automated Checks
    regonChecked: boolean;
    whiteListVatChecked: boolean;
    whiteListAccountMatch: boolean; // Bank IBAN registered on Biała Lista
    viesEuChecked: boolean;
    sanctionListCleared: boolean;

    // Financial & Governance Parameters
    requestedCreditLimitPln?: number;
    approvedCreditLimitPln?: number;
    paymentTerms?: 'NET_15' | 'NET_30' | 'NET_60' | 'PREPAYMENT';
    notes?: string;
    documents: KycDocument[];
}

export interface TenantRecord {
    id: string;
    name: string;
    nip: string;
    krs?: string;
    regon?: string;
    iban?: string;
    role: 'BUYER' | 'SUPPLIER' | 'LOGISTICS_CARRIER';
    kycStatus: 'VERIFIED' | 'PENDING_AUDIT' | 'REJECTED' | 'NOT_SUBMITTED';
    tradeCreditLimitPln: number;
    creditUsedPln: number;
    paymentTerms: string;
    joinedDate: string;
    kycApplicationId?: string;
}

export interface SubmitKycInput {
    tenantId?: string;
    companyName: string;
    nip: string;
    krs: string;
    regon: string;
    iban: string;
    role: 'BUYER' | 'SUPPLIER' | 'LOGISTICS_CARRIER';
    contactEmail: string;
    contactPhone: string;
    address: string;
    requestedCreditLimitPln?: number;
    documents?: { name: string; type: KycDocument['type']; fileName: string; fileSize: string }[];
}

export interface ReviewKycInput {
    applicationId: string;
    action: 'APPROVE' | 'REJECT';
    approvedCreditLimitPln?: number;
    paymentTerms?: 'NET_15' | 'NET_30' | 'NET_60' | 'PREPAYMENT';
    rejectionReason?: string;
    notes?: string;
}
