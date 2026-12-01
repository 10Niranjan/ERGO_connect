import {
  Alert,
  Autocomplete,
  Button,
  Checkbox,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  MenuItem,
  Stack,
  TextField,
  Typography,
} from '@mui/material'
import { useState, type FormEvent } from 'react'
import { useMasterOptionsQuery } from '@/utils/masterData'
import { problemMessage } from '@/utils/problem'
import type { Company } from '../companiesApi'
import { useSaveRegistrationMutation, type Registration, type RegistrationDetails } from '../services/registrationApi'
import type { RegistrationTab } from './RegistrationTabs'

type TextKey = 'spareCapacity' | 'partSizeRange' | 'partWeightRange' | 'productsBought' | 'yearlyVolume' | 'inspectionEquipment' | 'msmeNumber' | 'iecCode'
type NumberKey = 'shiftsPerDay' | 'rejectionPpm' | 'onTimePercent'
type FlagKey = 'noSubcontracting' | 'noCertificates' | 'noPpap' | 'noQualityFigures'
type Row = Record<string, string>

const FACTORY: [string, string, number, boolean][] = [
  ['name', 'Name', 200, false],
  ['address', 'Address', 500, true],
  ['city', 'City', 100, true],
  ['country', 'Country', 100, true],
]
const MACHINE: [string, string, number, boolean][] = [
  ['machine', 'Machine', 200, true],
  ['make', 'Make', 200, false],
  ['capacity', 'Size or capacity', 200, false],
  ['quantity', 'How many', 6, true],
]

/**
 * Edits one of the three tabs. The save sends the whole registration (the other tabs unchanged) with the version this
 * dialog was opened on, so it can never undo what somebody else saved in the meantime.
 */
export function RegistrationDialog({ company, tab, current, onClose }: { company: Company; tab: RegistrationTab; current: Registration; onClose: () => void }) {
  const [save, { isLoading, error }] = useSaveRegistrationMutation()
  const [opened] = useState(current.version)
  const [d, setD] = useState<RegistrationDetails>(current.details)
  const [factories, setFactories] = useState<Row[]>(() =>
    current.details.factories.map((f) => ({ name: f.name ?? '', address: f.address, city: f.city, country: f.country })),
  )
  const [machines, setMachines] = useState<Row[]>(() =>
    current.details.machines.map((m) => ({ machine: m.machine, make: m.make ?? '', capacity: m.capacity ?? '', quantity: String(m.quantity) })),
  )
  const supplier = company.type === 'SUPPLIER'
  const set = (change: Partial<RegistrationDetails>) => setD((old) => ({ ...old, ...change }))

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const details: RegistrationDetails = {
      ...d,
      factories: factories.map((f) => ({ name: f.name || null, address: f.address, city: f.city, country: f.country })),
      machines: machines.map((m) => ({ machine: m.machine, make: m.make || null, capacity: m.capacity || null, quantity: Number(m.quantity) })),
    }
    try {
      await save({ companyId: company.id, version: opened, details }).unwrap()
      onClose()
    } catch {
      // shown below
    }
  }

  const text = (key: TextKey, label: string, maxLength: number, multiline = false) => (
    <TextField
      label={label}
      value={d[key] ?? ''}
      onChange={(e) => set({ [key]: e.target.value || null })}
      multiline={multiline}
      minRows={multiline ? 3 : undefined}
      slotProps={{ htmlInput: { maxLength } }}
    />
  )
  const number = (key: NumberKey, label: string, min: number, max: number, step = 1) => (
    <TextField
      label={label}
      type="number"
      value={d[key] ?? ''}
      onChange={(e) => set({ [key]: e.target.value === '' ? null : Number(e.target.value) })}
      slotProps={{ htmlInput: { min, max, step } }}
    />
  )
  const flag = (key: FlagKey, label: string) => (
    <FormControlLabel control={<Checkbox checked={d[key]} onChange={(e) => set({ [key]: e.target.checked })} />} label={label} />
  )

  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="md">
      <form onSubmit={handleSubmit}>
        <DialogTitle>
          {tab[0].toUpperCase() + tab.slice(1)} of {company.profile.name}
        </DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          {tab === 'process' && supplier && (
            <>
              <Picker list="processes" label="Manufacturing processes" ids={d.processIds} names={current.names.processes} onChange={(processIds) => set({ processIds })} />
              <Picker
                list="processes"
                label="Processes they subcontract"
                ids={d.subcontractedProcessIds}
                names={current.names.processes}
                onChange={(subcontractedProcessIds) => set({ subcontractedProcessIds })}
              />
              {flag('noSubcontracting', 'Nothing is subcontracted')}
              <Picker list="materials" label="Materials handled" ids={d.materialIds} names={current.names.materials} onChange={(materialIds) => set({ materialIds })} />
              <Picker
                list="coatings"
                label="Coatings and surface treatments"
                ids={d.coatings.map((c) => c.coatingId)}
                names={current.names.coatings}
                onChange={(ids) =>
                  set({ coatings: ids.map((coatingId) => d.coatings.find((c) => c.coatingId === coatingId) ?? { coatingId, outsourced: false }) })
                }
              />
              {d.coatings.map((coating) => (
                <FormControlLabel
                  key={coating.coatingId}
                  control={
                    <Checkbox
                      checked={coating.outsourced}
                      onChange={(e) =>
                        set({ coatings: d.coatings.map((c) => (c.coatingId === coating.coatingId ? { ...c, outsourced: e.target.checked } : c)) })
                      }
                    />
                  }
                  label={<OutsourcedLabel id={coating.coatingId} names={current.names.coatings} />}
                />
              ))}
              <Rows title="Factory addresses" add="Add factory" columns={FACTORY} rows={factories} onChange={setFactories} max={50} />
              <Rows title="Main machines (or upload a list)" add="Add machine" columns={MACHINE} rows={machines} onChange={setMachines} max={500} />
              {number('shiftsPerDay', 'Shifts per day', 1, 4)}
              {text('spareCapacity', 'Spare capacity', 200)}
              {text('partSizeRange', 'Part size range', 200)}
              {text('partWeightRange', 'Part weight range', 200)}
            </>
          )}
          {tab === 'process' && !supplier && (
            <>
              {text('productsBought', 'Products and parts they buy', 1000, true)}
              {text('yearlyVolume', 'Expected yearly volume', 200)}
            </>
          )}
          {tab === 'quality' && (
            <>
              {flag('noCertificates', 'The company has no certificates')}
              {supplier && (
                <>
                  {text('inspectionEquipment', 'Inspection and measuring equipment', 2000, true)}
                  <Stack direction="row" useFlexGap sx={{ flexWrap: 'wrap', alignItems: 'center' }}>
                    <Typography sx={{ mr: 2 }}>PPAP levels</Typography>
                    {[1, 2, 3, 4, 5].map((level) => (
                      <FormControlLabel
                        key={level}
                        control={
                          <Checkbox
                            checked={d.ppapLevels.includes(level)}
                            onChange={(e) => set({ ppapLevels: e.target.checked ? [...d.ppapLevels, level] : d.ppapLevels.filter((l) => l !== level) })}
                          />
                        }
                        label={String(level)}
                      />
                    ))}
                  </Stack>
                  {flag('noPpap', 'No PPAP capability')}
                  {number('rejectionPpm', 'Rejection rate (PPM)', 0, 1000000)}
                  {number('onTimePercent', 'On-time delivery (%)', 0, 100, 0.01)}
                  {flag('noQualityFigures', 'Quality figures are not available')}
                </>
              )}
            </>
          )}
          {tab === 'compliance' && (
            <>
              <TextField
                select
                label="MSME / Udyam registration"
                value={d.msme == null ? '' : String(d.msme)}
                onChange={(e) => set({ msme: e.target.value === '' ? null : e.target.value === 'true' })}
              >
                <MenuItem value="">Not answered</MenuItem>
                <MenuItem value="true">Yes</MenuItem>
                <MenuItem value="false">No</MenuItem>
              </TextField>
              {d.msme && text('msmeNumber', 'MSME / Udyam number', 50)}
              {text('iecCode', 'Import-export code (IEC)', 50)}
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

/** Several entries of a master list. A retired entry that is already chosen stays choosable. */
function Picker({ list, label, ids, names, onChange }: { list: string; label: string; ids: number[]; names: Record<number, string>; onChange: (ids: number[]) => void }) {
  const { data: options = [] } = useMasterOptionsQuery(list)
  const label_ = (id: number) => options.find((o) => o.id === id)?.name ?? names[id] ?? String(id)
  return (
    <Autocomplete
      multiple
      disableCloseOnSelect
      options={[...new Set([...ids, ...options.map((o) => o.id)])]}
      value={ids}
      getOptionLabel={label_}
      getOptionKey={(id) => id}
      onChange={(_event, value) => onChange(value)}
      renderInput={(params) => <TextField {...params} label={label} />}
    />
  )
}

function OutsourcedLabel({ id, names }: { id: number; names: Record<number, string> }) {
  const { data: options = [] } = useMasterOptionsQuery('coatings')
  return <>{options.find((o) => o.id === id)?.name ?? names[id] ?? id}: outsourced</>
}

function Rows({
  title,
  add,
  columns,
  rows,
  onChange,
  max,
}: {
  title: string
  add: string
  columns: [string, string, number, boolean][]
  rows: Row[]
  onChange: (rows: Row[]) => void
  max: number
}) {
  return (
    <Stack spacing={1}>
      <Typography variant="subtitle1" component="h3">
        {title}
      </Typography>
      {rows.map((row, index) => (
        // the rows have no identity of their own and every field is controlled, so the position is the key
        <Stack key={index} direction={{ xs: 'column', md: 'row' }} spacing={1}>
          {columns.map(([key, label, maxLength, required]) => (
            <TextField
              key={key}
              size="small"
              fullWidth
              label={label}
              required={required}
              type={key === 'quantity' ? 'number' : 'text'}
              value={row[key]}
              onChange={(e) => onChange(rows.map((r, i) => (i === index ? { ...r, [key]: e.target.value } : r)))}
              slotProps={{ htmlInput: key === 'quantity' ? { min: 1, max: 100000 } : { maxLength } }}
            />
          ))}
          <Button color="error" aria-label={`Remove ${title} row ${index + 1}`} onClick={() => onChange(rows.filter((_, i) => i !== index))}>
            Remove
          </Button>
        </Stack>
      ))}
      <Button
        variant="outlined"
        disabled={rows.length >= max}
        onClick={() => onChange([...rows, Object.fromEntries(columns.map(([key]) => [key, key === 'quantity' ? '1' : '']))])}
        sx={{ alignSelf: 'flex-start' }}
      >
        {add}
      </Button>
    </Stack>
  )
}
