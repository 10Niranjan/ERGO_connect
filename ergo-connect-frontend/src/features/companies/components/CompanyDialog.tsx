import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, TextField } from '@mui/material'
import { useState, type FormEvent } from 'react'
import { useAppSelector } from '../../../app/store'
import type { CompanyType } from '../../../auth/authSlice'
import { problemMessage } from '../../../shared/problem'
import {
  BUSINESS_TYPE_LABELS,
  TYPE_LABELS,
  useCreateCompanyMutation,
  useUpdateCompanyMutation,
  type Company,
  type CompanyProfile,
} from '../companiesApi'

type TextKey = Exclude<keyof CompanyProfile, 'name' | 'rfqPrefix' | 'businessType' | 'yearEstablished' | 'employeeCount'>

// The text fields of the profile (SRS 13.2.1 and the client's registration items), in form order, with the backend's limits.
const DETAILS: [TextKey, string, number][] = [
  ['shortName', 'Short or trading name', 100],
  ['addressLine1', 'Address line 1', 200],
  ['addressLine2', 'Address line 2', 200],
  ['city', 'City', 100],
  ['state', 'State', 100],
  ['country', 'Country', 100],
  ['postalCode', 'Postal code', 20],
  ['taxId', 'Registration or tax number', 50],
  ['website', 'Website', 200],
  ['industries', 'Industries served', 500],
  ['primaryContactName', 'Primary contact name', 200],
  ['primaryContactJobTitle', 'Primary contact job title', 100],
  ['primaryContactEmail', 'Primary contact email', 254],
  ['primaryContactPhone', 'Primary contact phone', 30],
]

// What the client requires before a company can be sent for approval; the backend enforces it.
const NEEDED_FOR_APPROVAL = new Set<keyof CompanyProfile>([
  'addressLine1',
  'city',
  'state',
  'postalCode',
  'country',
  'taxId',
  'primaryContactName',
  'primaryContactJobTitle',
  'primaryContactEmail',
  'primaryContactPhone',
])

interface Props {
  /** null = add a new company of one of {@link types} */
  company: Company | null
  types?: CompanyType[]
  onClose: () => void
}

export function CompanyDialog({ company, types = ['CUSTOMER', 'SUPPLIER'], onClose }: Props) {
  const [createCompany, creating] = useCreateCompanyMutation()
  const [updateCompany, updating] = useUpdateCompanyMutation()
  const error = creating.error ?? updating.error
  const ergoUser = useAppSelector((state) => state.auth.session?.user.companyType === 'ERGO')
  const [newType, setNewType] = useState<CompanyType>(types[0])
  // Only ERGO sets the RFQ prefix, and only a customer's RFQs carry it.
  const showPrefix = ergoUser && (company ? company.type === 'CUSTOMER' : newType === 'CUSTOMER')

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const text = (name: string) => String(form.get(name) ?? '').trim() || null
    const number = (name: string) => (text(name) === null ? null : Number(text(name)))
    const profile = {
      ...Object.fromEntries(DETAILS.map(([name]) => [name, text(name)])),
      businessType: text('businessType'),
      yearEstablished: number('yearEstablished'),
      employeeCount: number('employeeCount'),
      name: String(form.get('name')).trim(),
      rfqPrefix: showPrefix ? text('rfqPrefix')?.toUpperCase() ?? null : (company?.profile.rfqPrefix ?? null),
    } as CompanyProfile
    try {
      if (company) {
        await updateCompany({ id: company.id, profile }).unwrap()
      } else {
        await createCompany({ type: form.get('type') as CompanyType, profile }).unwrap()
      }
      onClose()
    } catch {
      // shown below
    }
  }

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <form onSubmit={handleSubmit}>
        <DialogTitle>{company ? `Edit ${company.profile.name}` : 'New company'}</DialogTitle>
        <DialogContent sx={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 2, pt: '8px !important' }}>
          {company?.status === 'INFO_REQUESTED' && company.reviewComment && (
            <Alert severity="info" sx={{ gridColumn: '1 / -1' }}>
              ERGO Management asks: {company.reviewComment}
            </Alert>
          )}
          {company ? (
            <>
              <TextField label="Code" value={company.code} disabled helperText="Cannot be changed" />
              <TextField label="Type" value={TYPE_LABELS[company.type]} disabled />
            </>
          ) : (
            <>
              <TextField label="Code" value="Given automatically" disabled helperText="CUS-00001 for customers, SUP-00001 for suppliers" />
              <TextField name="type" label="Type" select defaultValue={types[0]} required onChange={(e) => setNewType(e.target.value as CompanyType)}>
                {types.map((type) => (
                  <MenuItem key={type} value={type}>
                    {TYPE_LABELS[type]}
                  </MenuItem>
                ))}
              </TextField>
            </>
          )}
          <TextField
            name="name"
            label="Name"
            defaultValue={company?.profile.name}
            required
            slotProps={{ htmlInput: { maxLength: 200 } }}
            sx={{ gridColumn: '1 / -1' }}
          />
          <TextField
            name="businessType"
            label="Business type"
            select
            defaultValue={company?.profile.businessType ?? ''}
            helperText={ergoUser ? 'Needed for approval' : undefined}
          >
            <MenuItem value="">Not chosen</MenuItem>
            {Object.entries(BUSINESS_TYPE_LABELS).map(([value, label]) => (
              <MenuItem key={value} value={value}>
                {label}
              </MenuItem>
            ))}
          </TextField>
          <TextField
            name="yearEstablished"
            label="Year established"
            type="number"
            defaultValue={company?.profile.yearEstablished ?? ''}
            slotProps={{ htmlInput: { min: 1800, max: new Date().getFullYear() } }}
          />
          <TextField
            name="employeeCount"
            label="Number of employees"
            type="number"
            defaultValue={company?.profile.employeeCount ?? ''}
            slotProps={{ htmlInput: { min: 1, max: 10000000 } }}
          />
          {DETAILS.map(([name, label, maxLength]) => (
            <TextField
              key={name}
              name={name}
              label={label}
              type={name === 'primaryContactEmail' ? 'email' : 'text'}
              defaultValue={company?.profile[name] ?? ''}
              helperText={ergoUser && NEEDED_FOR_APPROVAL.has(name) ? 'Needed for approval' : undefined}
              slotProps={{ htmlInput: { maxLength } }}
            />
          ))}
          {showPrefix && (
            <TextField
              name="rfqPrefix"
              label="RFQ prefix"
              defaultValue={company?.profile.rfqPrefix ?? ''}
              helperText={`2-6 letters or digits; RFQ numbers read IC-2026-001. ${
                company?.profile.rfqPrefix ? 'Left empty, the current one is kept.' : 'Left empty, it is filled from the name.'
              }`}
              slotProps={{ htmlInput: { maxLength: 6, pattern: '[A-Za-z0-9]{2,6}', style: { textTransform: 'uppercase' } } }}
              sx={{ gridColumn: '1 / -1' }}
            />
          )}
          {!company && (
            <Alert severity="info" sx={{ gridColumn: '1 / -1' }}>
              The company is saved as a draft. When the fields marked "Needed for approval" are filled in, use Send for approval: ERGO
              Management then approves it, rejects it or asks for more information. Only an approved company can be used and have users.
            </Alert>
          )}
          {error && (
            <Alert severity="error" sx={{ gridColumn: '1 / -1' }}>
              {problemMessage(error)}
            </Alert>
          )}
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" loading={creating.isLoading || updating.isLoading}>
            {company ? 'Save' : 'Add company'}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  )
}
