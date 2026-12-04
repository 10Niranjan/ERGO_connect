import { api } from '@/services/baseApi'
import type { CompanyType } from '@/features/auth/store/authSlice'

export type CompanyStatus = 'DRAFT' | 'PENDING_APPROVAL' | 'INFO_REQUESTED' | 'ACTIVE' | 'INACTIVE' | 'REJECTED' | 'SUSPENDED'

/** Computed by the backend for the current user, role and company status. The UI shows exactly these. */
export type CompanyAction =
  | 'EDIT'
  | 'SEND_FOR_APPROVAL'
  | 'APPROVE'
  | 'REJECT'
  | 'REQUEST_INFO'
  | 'ACTIVATE'
  | 'DEACTIVATE'
  | 'ADD_USER'
  | 'VIEW_ASSESSMENTS'
  | 'VIEW_FINANCIAL'
  | 'SUSPEND'
  | 'LIFT_SUSPENSION'

export interface CompanyProfile {
  name: string
  addressLine1: string | null
  addressLine2: string | null
  city: string | null
  state: string | null
  country: string | null
  postalCode: string | null
  taxId: string | null
  website: string | null
  primaryContactName: string | null
  primaryContactEmail: string | null
  primaryContactPhone: string | null
  /** Prefix of this customer's RFQ numbers (IC in IC-2026-001); ERGO sets it, null = initials of the name. */
  rfqPrefix: string | null
  shortName: string | null
  businessType: BusinessType | null
  yearEstablished: number | null
  employeeCount: number | null
  industries: string | null
  primaryContactJobTitle: string | null
}

export type BusinessType = 'MANUFACTURER' | 'TRADER_DISTRIBUTOR' | 'OEM' | 'SERVICE_PROVIDER'

export const BUSINESS_TYPE_LABELS: Record<BusinessType, string> = {
  MANUFACTURER: 'Manufacturer',
  TRADER_DISTRIBUTOR: 'Trader / distributor',
  OEM: 'OEM',
  SERVICE_PROVIDER: 'Service provider',
}

export type ContactRole = 'COMMERCIAL' | 'QUALITY' | 'ACCOUNTS' | 'LOGISTICS' | 'MANAGEMENT'

/** The five roles the client listed, in their order; each names one responsible person. */
export const CONTACT_ROLE_LABELS: Record<ContactRole, string> = {
  COMMERCIAL: 'Commercial',
  QUALITY: 'Quality',
  ACCOUNTS: 'Accounts',
  LOGISTICS: 'Logistics',
  MANAGEMENT: 'Management',
}

export interface Contact {
  id: number
  name: string
  jobTitle: string | null
  email: string
  phone: string | null
  roles: ContactRole[]
}

export interface Contacts {
  /** Sent back on save: a save made on an older state is refused. */
  version: number
  mainContactRoles: ContactRole[]
  contacts: Contact[]
  /** Whether the current user may change them now (the backend's own check). */
  editable: boolean
}

export interface ContactsInput {
  version: number
  mainContactRoles: ContactRole[]
  /** The whole list: a contact left out is removed; one without an id is new. */
  contacts: (Omit<Contact, 'id'> & { id: number | null })[]
}

export interface Company {
  id: number
  code: string
  type: CompanyType
  status: CompanyStatus
  profile: CompanyProfile
  actions: CompanyAction[]
  /** ERGO only: Management's latest review comment (its question when it asked for more information). */
  reviewComment?: string | null
  /** ERGO only: what is still needed before the company can be sent for approval (client question 15). */
  missing?: string[]
  /** ERGO only: why ERGO Management suspended it, while it is suspended. */
  suspensionReason?: string | null
}

/** What suspending a company would stop now (decisions D5, D6); shown before ERGO Management confirms. */
export interface SuspensionImpact {
  rfqsCancelled: number
  rfqsEndedApproved: number
  quotationsWithdrawn: number
  supplierQuotesTakenBack: number
}

export interface CompanyFilter {
  type?: CompanyType
  status?: CompanyStatus
}

/** ERGO Management's three decisions on a pending company (client question 13); also the endpoint names. */
export type ReviewDecision = 'approve' | 'reject' | 'request-info'

export const TYPE_LABELS: Record<CompanyType, string> = { ERGO: 'ERGO', CUSTOMER: 'Customer', SUPPLIER: 'Supplier' }

export const STATUS_COLORS: Record<CompanyStatus, 'default' | 'success' | 'warning' | 'error' | 'info'> = {
  DRAFT: 'default',
  PENDING_APPROVAL: 'warning',
  INFO_REQUESTED: 'info',
  ACTIVE: 'success',
  INACTIVE: 'default',
  REJECTED: 'error',
  SUSPENDED: 'error',
}

export const STATUS_LABELS: Record<CompanyStatus, string> = {
  DRAFT: 'Draft',
  PENDING_APPROVAL: 'Pending approval',
  INFO_REQUESTED: 'More information requested',
  ACTIVE: 'Active',
  INACTIVE: 'Inactive',
  REJECTED: 'Rejected',
  SUSPENDED: 'Suspended',
}

const companiesApi = api.enhanceEndpoints({ addTagTypes: ['Company', 'User', 'Rfq', 'Quote', 'CustomerQuote'] }).injectEndpoints({
  endpoints: (build) => ({
    // the approved supplier list is { type: 'SUPPLIER', status: 'ACTIVE' }; the backend narrows within the caller's scope
    companies: build.query<Company[], CompanyFilter | void>({
      query: (filter) => ({ url: '/companies', params: filter ?? undefined }),
      providesTags: ['Company'],
    }),
    company: build.query<Company, number>({
      query: (id) => ({ url: `/companies/${id}` }),
      providesTags: ['Company'],
    }),
    companyContacts: build.query<Contacts, number>({
      query: (id) => ({ url: `/companies/${id}/contacts` }),
      providesTags: ['Company'], // what may be edited follows the company's status
    }),
    saveCompanyContacts: build.mutation<Contacts, { id: number; contacts: ContactsInput }>({
      query: ({ id, contacts }) => ({ url: `/companies/${id}/contacts`, method: 'PUT', body: contacts }),
      invalidatesTags: ['Company'], // the "still needed" list follows the contact roles
    }),
    // the company number (CUS-00001 / SUP-00001) is given by the backend
    createCompany: build.mutation<Company, { type: CompanyType; profile: CompanyProfile }>({
      query: (body) => ({ url: '/companies', method: 'POST', body }),
      invalidatesTags: ['Company', 'User'], // a KAM's new customer is assigned to them
    }),
    updateCompany: build.mutation<Company, { id: number; profile: CompanyProfile }>({
      query: ({ id, profile }) => ({ url: `/companies/${id}`, method: 'PUT', body: profile }),
      invalidatesTags: ['Company', 'User'], // user rows show company names
    }),
    reviewCompany: build.mutation<Company, { id: number; decision: ReviewDecision; comment: string }>({
      query: ({ id, decision, comment }) => ({ url: `/companies/${id}/${decision}`, method: 'POST', body: { comment } }),
      invalidatesTags: ['Company'],
    }),
    // a draft, a company sent back for more information or a rejected one goes (again) to ERGO Management
    sendCompanyForApproval: build.mutation<Company, number>({
      query: (id) => ({ url: `/companies/${id}/send-for-approval`, method: 'POST' }),
      invalidatesTags: ['Company'],
    }),
    // ERGO Management, always with a reason (client question 18)
    suspendCompany: build.mutation<Company, { id: number; lift: boolean; reason: string }>({
      query: ({ id, lift, reason }) => ({ url: `/companies/${id}/${lift ? 'lift-suspension' : 'suspend'}`, method: 'POST', body: { reason } }),
      invalidatesTags: ['Company', 'Rfq', 'Quote', 'CustomerQuote'], // a suspension ends RFQs and quotations
    }),
    suspensionImpact: build.query<SuspensionImpact, number>({
      query: (id) => ({ url: `/companies/${id}/suspension-impact` }),
      keepUnusedDataFor: 0, // always what it would stop now
    }),
    setCompanyActive: build.mutation<Company, { id: number; active: boolean }>({
      query: ({ id, active }) => ({ url: `/companies/${id}/active`, method: 'PUT', body: { active } }),
      invalidatesTags: ['Company'],
    }),
  }),
})

export const {
  useCompaniesQuery,
  useCompanyQuery,
  useCompanyContactsQuery,
  useSaveCompanyContactsMutation,
  useCreateCompanyMutation,
  useUpdateCompanyMutation,
  useReviewCompanyMutation,
  useSendCompanyForApprovalMutation,
  useSetCompanyActiveMutation,
  useSuspendCompanyMutation,
  useSuspensionImpactQuery,
} = companiesApi
