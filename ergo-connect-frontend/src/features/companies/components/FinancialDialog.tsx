import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography } from '@mui/material'
import { useState, type FormEvent, type ReactNode } from 'react'
import { useMasterOptionsQuery } from '@/utils/masterData'
import { problemMessage } from '@/utils/problem'
import type { Company } from '../companiesApi'
import { BUSINESS_MODEL_LABELS, useSaveFinancialMutation, type BusinessModel, type Financial } from '../services/financialApi'

type Row = Record<string, string>
const thisYear = new Date().getFullYear()
const str = (value: number | string | null) => (value == null ? '' : String(value))
const num = (value: string) => (value === '' ? null : Number(value))

/** Saves the whole tab with the version it was opened on, so it can never undo what somebody else saved meanwhile. */
export function FinancialDialog({ company, current, onClose }: { company: Company; current: Financial; onClose: () => void }) {
  const [save, { isLoading, error }] = useSaveFinancialMutation()
  const { data: terms = [] } = useMasterOptionsQuery('payment-terms')
  const [opened] = useState(current.version)
  const d = current.details
  const supplier = company.type === 'SUPPLIER'
  const [f, setF] = useState<Row>({
    paymentTermId: str(d.paymentTermId),
    creditLimit: str(d.creditLimit),
    creditCurrencyId: str(d.creditCurrencyId),
    creditDays: str(d.creditDays),
    businessModel: d.businessModel ?? '',
    insured: str(d.insured as unknown as string | null),
    insurer: d.insurer ?? '',
    insuranceCover: str(d.insuranceCover),
    insuranceCurrencyId: str(d.insuranceCurrencyId),
    insuranceValidUntil: d.insuranceValidUntil ?? '',
  })
  const [turnover, setTurnover] = useState<Row[]>(() =>
    d.turnover.map((t) => ({ year: String(t.year), amount: String(t.amount), currencyId: String(t.currencyId) })),
  )
  const [customers, setCustomers] = useState<Row[]>(() => d.mainCustomers.map((c) => ({ name: c.name, sharePercent: String(c.sharePercent) })))

  const bind = (key: string) => ({ value: f[key], onChange: (e: { target: { value: string } }) => setF((old) => ({ ...old, [key]: e.target.value })) })
  const inRow = (rows: Row[], set: (rows: Row[]) => void, index: number, key: string) => ({
    value: rows[index][key],
    onChange: (e: { target: { value: string } }) => set(rows.map((r, i) => (i === index ? { ...r, [key]: e.target.value } : r))),
  })

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    try {
      await save({
        companyId: company.id,
        version: opened,
        details: {
          turnover: turnover.map((t) => ({ year: Number(t.year), amount: Number(t.amount), currencyId: Number(t.currencyId) })),
          paymentTermId: num(f.paymentTermId),
          creditLimit: num(f.creditLimit),
          creditCurrencyId: num(f.creditCurrencyId),
          creditDays: num(f.creditDays),
          businessModel: (f.businessModel || null) as BusinessModel | null,
          mainCustomers: customers.map((c) => ({ name: c.name, sharePercent: Number(c.sharePercent) })),
          insured: f.insured === '' ? null : f.insured === 'true',
          insurer: f.insurer || null,
          insuranceCover: num(f.insuranceCover),
          insuranceCurrencyId: num(f.insuranceCurrencyId),
          insuranceValidUntil: f.insuranceValidUntil || null,
        },
      }).unwrap()
      onClose()
    } catch {
      // shown below
    }
  }

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <form onSubmit={handleSubmit}>
        <DialogTitle>Financial information of {company.profile.name}</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          <Rows title="Annual turnover, last three years" add="Add year" max={3} rows={turnover} onChange={setTurnover} empty={{ year: '', amount: '', currencyId: '' }}>
            {(i) => (
              <>
                <TextField size="small" fullWidth required type="number" label="Year" {...inRow(turnover, setTurnover, i, 'year')} slotProps={{ htmlInput: { min: thisYear - 5, max: thisYear } }} />
                <TextField size="small" fullWidth required type="number" label="Amount" {...inRow(turnover, setTurnover, i, 'amount')} slotProps={{ htmlInput: { min: 0, step: 0.01 } }} />
                <Currency small required label="Currency" known={current.currencies} {...inRow(turnover, setTurnover, i, 'currencyId')} />
              </>
            )}
          </Rows>
          <TextField select label="Payment terms" {...bind('paymentTermId')}>
            <MenuItem value="">Not chosen</MenuItem>
            {d.paymentTermId != null && !terms.some((t) => t.id === d.paymentTermId) && (
              <MenuItem value={String(d.paymentTermId)}>{current.paymentTermName}</MenuItem>
            )}
            {terms.map((t) => (
              <MenuItem key={t.id} value={String(t.id)}>
                {t.name}
              </MenuItem>
            ))}
          </TextField>
          {!supplier && (
            <>
              <TextField type="number" label="Approved credit limit" {...bind('creditLimit')} slotProps={{ htmlInput: { min: 0, step: 0.01 } }} />
              <Currency label="Credit limit currency" known={current.currencies} required={f.creditLimit !== ''} {...bind('creditCurrencyId')} />
              <TextField type="number" label="Credit period (days)" {...bind('creditDays')} slotProps={{ htmlInput: { min: 1, max: 365 } }} />
              <TextField select label="Business model" {...bind('businessModel')}>
                <MenuItem value="">Not chosen</MenuItem>
                {Object.entries(BUSINESS_MODEL_LABELS).map(([value, label]) => (
                  <MenuItem key={value} value={value}>
                    {label}
                  </MenuItem>
                ))}
              </TextField>
            </>
          )}
          {supplier && (
            <>
              <Rows title="Main customers and their share of turnover" add="Add customer" max={50} rows={customers} onChange={setCustomers} empty={{ name: '', sharePercent: '' }}>
                {(i) => (
                  <>
                    <TextField size="small" fullWidth required label="Customer" {...inRow(customers, setCustomers, i, 'name')} slotProps={{ htmlInput: { maxLength: 200 } }} />
                    <TextField size="small" fullWidth required type="number" label="Share of turnover (%)" {...inRow(customers, setCustomers, i, 'sharePercent')} slotProps={{ htmlInput: { min: 0.01, max: 100, step: 0.01 } }} />
                  </>
                )}
              </Rows>
              <TextField select label="Product liability insurance" {...bind('insured')}>
                <MenuItem value="">Not answered</MenuItem>
                <MenuItem value="true">Yes</MenuItem>
                <MenuItem value="false">No</MenuItem>
              </TextField>
              {f.insured === 'true' && (
                <>
                  <TextField label="Insurer" {...bind('insurer')} slotProps={{ htmlInput: { maxLength: 200 } }} />
                  <TextField type="number" label="Cover amount" {...bind('insuranceCover')} slotProps={{ htmlInput: { min: 0.01, step: 0.01 } }} />
                  <Currency label="Cover currency" known={current.currencies} required={f.insuranceCover !== ''} {...bind('insuranceCurrencyId')} />
                  <TextField type="date" label="Valid until" {...bind('insuranceValidUntil')} slotProps={{ inputLabel: { shrink: true } }} />
                </>
              )}
            </>
          )}
          {error && <Alert severity="error">{problemMessage(error)}</Alert>}
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" loading={isLoading}>
            Save
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  )
}

/** Active currencies, plus the ones already in use. */
function Currency({ known, small, ...field }: {
  known: Record<number, string>
  small?: boolean
  label: string
  required?: boolean
  value: string
  onChange: (e: { target: { value: string } }) => void
}) {
  const { data: options = [] } = useMasterOptionsQuery('currencies')
  const codes: Record<string, string> = { ...known, ...Object.fromEntries(options.map((o) => [o.id, o.code])) }
  return (
    <TextField select size={small ? 'small' : undefined} fullWidth={small} {...field}>
      <MenuItem value="">Not chosen</MenuItem>
      {Object.entries(codes).map(([id, code]) => (
        <MenuItem key={id} value={id}>
          {code}
        </MenuItem>
      ))}
    </TextField>
  )
}

function Rows({ title, add, max, rows, onChange, empty, children }: {
  title: string
  add: string
  max: number
  rows: Row[]
  onChange: (rows: Row[]) => void
  empty: Row
  children: (index: number) => ReactNode
}) {
  return (
    <Stack spacing={1}>
      <Typography variant="subtitle1" component="h3">
        {title}
      </Typography>
      {rows.map((_row, index) => (
        // the rows have no identity of their own and every field is controlled, so the position is the key
        <Stack key={index} direction={{ xs: 'column', md: 'row' }} spacing={1}>
          {children(index)}
          <Button color="error" aria-label={`Remove ${title} row ${index + 1}`} onClick={() => onChange(rows.filter((_, i) => i !== index))}>
            Remove
          </Button>
        </Stack>
      ))}
      <Button variant="outlined" disabled={rows.length >= max} onClick={() => onChange([...rows, empty])} sx={{ alignSelf: 'flex-start' }}>
        {add}
      </Button>
    </Stack>
  )
}
