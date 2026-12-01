import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography } from '@mui/material'
import { useState, type FormEvent } from 'react'
import { problemMessage } from '@/utils/problem'
import { CONTACT_ROLE_LABELS, useSaveCompanyContactsMutation, type Company, type ContactRole, type Contacts } from '../companiesApi'

interface Person {
  /** Identifies the row while editing; a new person has no id yet. */
  key: string
  id: number | null
  name: string
  jobTitle: string
  email: string
  phone: string
}

const MAIN = 'main'
const ROLES = Object.keys(CONTACT_ROLE_LABELS) as ContactRole[]
const FIELDS: [keyof Omit<Person, 'key' | 'id'>, string, number, boolean][] = [
  ['name', 'Name', 200, true],
  ['jobTitle', 'Job title', 100, false],
  ['email', 'Email', 254, true],
  ['phone', 'Phone', 30, false],
]

/**
 * A company's further contacts, and who is responsible for each of the five roles. One drop-down per role, so a role
 * can only ever name one person; one person may be chosen for several.
 */
export function ContactsDialog({ company, current, onClose }: { company: Company; current: Contacts; onClose: () => void }) {
  const [save, { isLoading, error }] = useSaveCompanyContactsMutation()
  const [people, setPeople] = useState<Person[]>(() =>
    current.contacts.map((c) => ({ key: String(c.id), id: c.id, name: c.name, jobTitle: c.jobTitle ?? '', email: c.email, phone: c.phone ?? '' })),
  )
  const [holders, setHolders] = useState<Partial<Record<ContactRole, string>>>(() =>
    Object.fromEntries([
      ...current.mainContactRoles.map((role) => [role, MAIN]),
      ...current.contacts.flatMap((c) => c.roles.map((role) => [role, String(c.id)])),
    ]),
  )
  const [added, setAdded] = useState(0)
  const [opened] = useState(current.version)

  const change = (key: string, field: keyof Person, value: string) =>
    setPeople((list) => list.map((p) => (p.key === key ? { ...p, [field]: value } : p)))

  function add() {
    setPeople((list) => [...list, { key: `new-${added}`, id: null, name: '', jobTitle: '', email: '', phone: '' }])
    setAdded(added + 1)
  }

  function remove(key: string) {
    setPeople((list) => list.filter((p) => p.key !== key))
    setHolders((map) => Object.fromEntries(Object.entries(map).filter(([, holder]) => holder !== key)))
  }

  async function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const rolesOf = (holder: string) => ROLES.filter((role) => holders[role] === holder)
    try {
      await save({
        id: company.id,
        contacts: {
          // the version the dialog was opened on, not the latest one: these edits are based on it
          version: opened,
          mainContactRoles: rolesOf(MAIN),
          contacts: people.map((p) => ({
            id: p.id,
            name: p.name.trim(),
            jobTitle: p.jobTitle.trim() || null,
            email: p.email.trim(),
            phone: p.phone.trim() || null,
            roles: rolesOf(p.key),
          })),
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
        <DialogTitle>Contacts of {company.profile.name}</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          <Typography variant="subtitle1" component="h3">
            Further contacts
          </Typography>
          {people.length === 0 && (
            <Typography color="text.secondary">None. The main contact can be responsible for every role.</Typography>
          )}
          {people.map((person) => (
            <Stack key={person.key} direction={{ xs: 'column', md: 'row' }} spacing={1} sx={{ alignItems: { md: 'flex-start' } }}>
              {FIELDS.map(([field, label, maxLength, required]) => (
                <TextField
                  key={field}
                  size="small"
                  fullWidth
                  label={label}
                  type={field === 'email' ? 'email' : 'text'}
                  required={required}
                  value={person[field]}
                  onChange={(e) => change(person.key, field, e.target.value)}
                  slotProps={{ htmlInput: { maxLength } }}
                />
              ))}
              <Button color="error" onClick={() => remove(person.key)} aria-label={`Remove ${person.name || 'new contact'}`}>
                Remove
              </Button>
            </Stack>
          ))}
          <Button variant="outlined" onClick={add} disabled={people.length >= 20} sx={{ justifySelf: 'start' }}>
            Add contact
          </Button>

          <Typography variant="subtitle1" component="h3">
            Who is responsible
          </Typography>
          <Typography variant="body2" color="text.secondary">
            One person per role; the same person may hold several. Every role is needed before approval, and each further contact
            needs at least one.
          </Typography>
          {ROLES.map((role) => (
            <TextField
              key={role}
              select
              size="small"
              label={CONTACT_ROLE_LABELS[role]}
              value={holders[role] ?? ''}
              onChange={(e) => setHolders((map) => ({ ...map, [role]: e.target.value || undefined }))}
            >
              <MenuItem value="">Nobody yet</MenuItem>
              <MenuItem value={MAIN}>Main contact{company.profile.primaryContactName ? ` (${company.profile.primaryContactName})` : ''}</MenuItem>
              {people.map((person, index) => (
                <MenuItem key={person.key} value={person.key}>
                  {person.name || `New contact ${index + 1}`}
                </MenuItem>
              ))}
            </TextField>
          ))}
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
