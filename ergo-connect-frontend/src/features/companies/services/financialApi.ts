import { api } from '@/services/baseApi'

// The Financial tab (client items 14-21): for ERGO Management and the person who registered the company only. The backend
// answers 404 to everybody else.
// Amounts have at most 15 significant digits (the backend refuses more), so a JavaScript number holds them exactly.
export type BusinessModel = 'BUY_AND_RESELL' | 'COMMISSION' | 'SERVICE_FEE' | 'MIX'

export const BUSINESS_MODEL_LABELS: Record<BusinessModel, string> = {
  BUY_AND_RESELL: 'ERGO buys and resells',
  COMMISSION: 'Supplier invoices, ERGO commission',
  SERVICE_FEE: 'Service fee',
  MIX: 'Mix',
}

export type FinancialFileKind = 'FINANCIAL_STATEMENT' | 'CREDIT_REPORT'

export const FINANCIAL_FILE_LABELS: Record<FinancialFileKind, string> = {
  FINANCIAL_STATEMENT: 'Financial statement',
  CREDIT_REPORT: 'Credit report or rating',
}

export interface FinancialDetails {
  turnover: { year: number; amount: number; currencyId: number }[]
  paymentTermId: number | null
  creditLimit: number | null
  creditCurrencyId: number | null
  creditDays: number | null
  businessModel: BusinessModel | null
  mainCustomers: { name: string; sharePercent: number }[]
  insured: boolean | null
  insurer: string | null
  insuranceCover: number | null
  insuranceCurrencyId: number | null
  insuranceValidUntil: string | null
}

export interface Financial {
  /** Sent back on save: a save made on an older state is refused. */
  version: number
  editable: boolean
  details: FinancialDetails
  /** Codes of every currency in use by id, retired ones included. */
  currencies: Record<number, string>
  paymentTermName: string | null
  files: { id: number; kind: FinancialFileKind; fileName: string; size: number; addedBy: string; addedAt: string }[]
}

const financialApi = api.enhanceEndpoints({ addTagTypes: ['Company'] }).injectEndpoints({
  endpoints: (build) => ({
    financial: build.query<Financial, number>({
      query: (companyId) => `/companies/${companyId}/financial`,
      providesTags: ['Company'],
      keepUnusedDataFor: 0, // not kept in the browser once the tab is left
    }),
    saveFinancial: build.mutation<Financial, { companyId: number; version: number; details: FinancialDetails }>({
      query: ({ companyId, ...body }) => ({ url: `/companies/${companyId}/financial`, method: 'PUT', body }),
      invalidatesTags: ['Company'],
    }),
    addFinancialFile: build.mutation<void, { companyId: number; kind: FinancialFileKind; file: File }>({
      query: ({ companyId, kind, file }) => {
        const body = new FormData()
        body.append('info', new Blob([JSON.stringify({ kind })], { type: 'application/json' }))
        body.append('file', file)
        return { url: `/companies/${companyId}/financial/files`, method: 'POST', body }
      },
      invalidatesTags: ['Company'],
    }),
    removeFinancialFile: build.mutation<void, { companyId: number; fileId: number }>({
      query: ({ companyId, fileId }) => ({ url: `/companies/${companyId}/financial/files/${fileId}`, method: 'DELETE' }),
      invalidatesTags: ['Company'],
    }),
    downloadFinancialFile: build.mutation<string, { companyId: number; fileId: number }>({
      query: ({ companyId, fileId }) => ({
        url: `/companies/${companyId}/financial/files/${fileId}/content`,
        responseHandler: async (response) => (response.ok ? URL.createObjectURL(await response.blob()) : response.json()),
      }),
    }),
  }),
})

export const {
  useFinancialQuery,
  useSaveFinancialMutation,
  useAddFinancialFileMutation,
  useRemoveFinancialFileMutation,
  useDownloadFinancialFileMutation,
} = financialApi
