import { api } from '@/services/baseApi'

// The Process, Quality and Compliance tabs (client items 22-40). ERGO only; the backend decides who sees and edits them.
export type FileKind =
  | 'CERTIFICATE'
  | 'MACHINE_LIST'
  | 'QUALITY_MANUAL'
  | 'REGISTRATION_CERTIFICATE'
  | 'NDA'
  | 'ENVIRONMENTAL_DECLARATION'
  | 'CODE_OF_CONDUCT'

export const FILE_KIND_LABELS: Record<FileKind, string> = {
  CERTIFICATE: 'Certificate',
  MACHINE_LIST: 'Machine list',
  QUALITY_MANUAL: 'Quality manual',
  REGISTRATION_CERTIFICATE: 'Registration certificate (GST, company, VAT)',
  NDA: 'Signed NDA or confidentiality agreement',
  ENVIRONMENTAL_DECLARATION: 'Environmental declaration (RoHS, REACH, conflict minerals, pollution control)',
  CODE_OF_CONDUCT: 'Signed supplier code of conduct',
}

export interface RegistrationDetails {
  processIds: number[]
  subcontractedProcessIds: number[]
  noSubcontracting: boolean
  materialIds: number[]
  coatings: { coatingId: number; outsourced: boolean }[]
  factories: { name: string | null; address: string; city: string; country: string }[]
  machines: { machine: string; make: string | null; capacity: string | null; quantity: number }[]
  shiftsPerDay: number | null
  spareCapacity: string | null
  partSizeRange: string | null
  partWeightRange: string | null
  productsBought: string | null
  yearlyVolume: string | null
  noCertificates: boolean
  inspectionEquipment: string | null
  ppapLevels: number[]
  noPpap: boolean
  rejectionPpm: number | null
  onTimePercent: number | null
  noQualityFigures: boolean
  msme: boolean | null
  msmeNumber: string | null
  iecCode: string | null
}

export interface RegistrationFile {
  id: number
  kind: FileKind
  fileName: string
  size: number
  certificateType: string | null
  certificateNo: string | null
  issuedBy: string | null
  validUntil: string | null
  expired: boolean
  signedOn: string | null
  addedBy: string | null
  addedAt: string
}

export interface Registration {
  /** Sent back on save: a save made on an older state is refused. */
  version: number
  editable: boolean
  details: RegistrationDetails
  /** Names of every chosen entry by id, retired ones included. */
  names: { processes: Record<number, string>; materials: Record<number, string>; coatings: Record<number, string> }
  files: RegistrationFile[]
}

export interface FileInfo {
  kind: FileKind
  certificateTypeId?: number
  certificateNo?: string
  issuedBy?: string
  validUntil?: string
  signedOn?: string
}

const registrationApi = api.enhanceEndpoints({ addTagTypes: ['Company'] }).injectEndpoints({
  endpoints: (build) => ({
    registration: build.query<Registration, number>({
      query: (companyId) => `/companies/${companyId}/registration`,
      providesTags: ['Company'], // what may be edited, and the version, follow the company
    }),
    saveRegistration: build.mutation<Registration, { companyId: number; version: number; details: RegistrationDetails }>({
      query: ({ companyId, ...body }) => ({ url: `/companies/${companyId}/registration`, method: 'PUT', body }),
      invalidatesTags: ['Company'],
    }),
    addRegistrationFile: build.mutation<RegistrationFile, { companyId: number; info: FileInfo; file: File }>({
      query: ({ companyId, info, file }) => {
        const body = new FormData()
        body.append('info', new Blob([JSON.stringify(info)], { type: 'application/json' }))
        body.append('file', file)
        return { url: `/companies/${companyId}/registration/files`, method: 'POST', body }
      },
      invalidatesTags: ['Company'],
    }),
    removeRegistrationFile: build.mutation<void, { companyId: number; fileId: number }>({
      query: ({ companyId, fileId }) => ({ url: `/companies/${companyId}/registration/files/${fileId}`, method: 'DELETE' }),
      invalidatesTags: ['Company'],
    }),
    downloadRegistrationFile: build.mutation<string, { companyId: number; fileId: number }>({
      query: ({ companyId, fileId }) => ({
        url: `/companies/${companyId}/registration/files/${fileId}/content`,
        responseHandler: async (response) => (response.ok ? URL.createObjectURL(await response.blob()) : response.json()),
      }),
    }),
  }),
})

export const {
  useRegistrationQuery,
  useSaveRegistrationMutation,
  useAddRegistrationFileMutation,
  useRemoveRegistrationFileMutation,
  useDownloadRegistrationFileMutation,
} = registrationApi
