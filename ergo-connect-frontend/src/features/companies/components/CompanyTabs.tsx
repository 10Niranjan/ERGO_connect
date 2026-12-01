import {
  Alert,
  Button,
  LinearProgress,
  Paper,
  Stack,
  Tab,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Tabs,
  Typography,
} from '@mui/material'
import { useState, type ReactNode } from 'react'
import { Facts } from '@/components/ui/Facts'
import { problemMessage } from '@/utils/problem'
import { BUSINESS_TYPE_LABELS, CONTACT_ROLE_LABELS, useCompanyContactsQuery, type Company, type ContactRole } from '../companiesApi'
import { ContactsDialog } from './ContactsDialog'
import { FinancialTab } from './FinancialTab'
import { RegistrationTabs, type RegistrationTab } from './RegistrationTabs'

type TabKey = 'general' | 'contacts' | 'financial' | RegistrationTab

/** The registration tabs of one company. */
export function CompanyTabs({ company }: { company: Company }) {
  const [tab, setTab] = useState<TabKey>('general')
  // Process, quality and compliance are ERGO-internal, for exactly those the server shows the audit reports to
  const internal = company.actions.includes('VIEW_ASSESSMENTS')
  // only ERGO Management and the person who registered the company
  const financial = company.actions.includes('VIEW_FINANCIAL')
  return (
    <Stack spacing={2}>
      <Tabs value={tab} onChange={(_event, value: TabKey) => setTab(value)} variant="scrollable" scrollButtons="auto">
        <Tab value="general" label="General" />
        <Tab value="contacts" label="Contacts" />
        {financial && <Tab value="financial" label="Financial" />}
        {internal && <Tab value="process" label="Process" />}
        {internal && <Tab value="quality" label="Quality" />}
        {internal && <Tab value="compliance" label="Compliance" />}
      </Tabs>
      {tab === 'general' && <General company={company} />}
      {tab === 'contacts' && <ContactsTab company={company} />}
      {financial && tab === 'financial' && <FinancialTab company={company} />}
      {internal && (tab === 'process' || tab === 'quality' || tab === 'compliance') && <RegistrationTabs company={company} tab={tab} />}
    </Stack>
  )
}

function General({ company }: { company: Company }) {
  const p = company.profile
  const text = (value: ReactNode) => value ?? '—'
  const address = [p.addressLine1, p.addressLine2, p.city, p.state, p.postalCode].filter(Boolean).join(', ')
  return (
    <Facts
      title="General"
      facts={[
        ['Legal name', p.name],
        ['Short or trading name', text(p.shortName)],
        ['Business type', p.businessType ? BUSINESS_TYPE_LABELS[p.businessType] : '—'],
        ['Country', text(p.country)],
        ['Registered address', address || '—'],
        ['Registration or tax number', text(p.taxId)],
        ['Website', text(p.website)],
        ['Year established', text(p.yearEstablished)],
        ['Number of employees', text(p.employeeCount)],
        ['Industries served', text(p.industries)],
        ...(company.type === 'CUSTOMER' ? ([['RFQ prefix', text(p.rfqPrefix)]] as [string, ReactNode][]) : []),
      ]}
    />
  )
}

function ContactsTab({ company }: { company: Company }) {
  const { data, isLoading, error } = useCompanyContactsQuery(company.id)
  const [editing, setEditing] = useState(false)
  if (isLoading) return <LinearProgress />
  if (!data) return <Alert severity="error">{problemMessage(error)}</Alert>

  const p = company.profile
  const main = { name: p.primaryContactName, jobTitle: p.primaryContactJobTitle, email: p.primaryContactEmail, phone: p.primaryContactPhone }
  const holder = (role: ContactRole) =>
    data.mainContactRoles.includes(role) ? main : data.contacts.find((c) => c.roles.includes(role))

  return (
    <Stack spacing={2}>
      <Facts
        title="Main contact"
        facts={[
          ['Name', main.name ?? '—'],
          ['Job title', main.jobTitle ?? '—'],
          ['Email', main.email ?? '—'],
          ['Phone', main.phone ?? '—'],
        ]}
      />
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
        <Typography variant="h6" component="h2">
          Who is responsible
        </Typography>
        {data.editable && (
          <Button variant="outlined" onClick={() => setEditing(true)}>
            Edit contacts
          </Button>
        )}
      </Stack>
      <TableContainer component={Paper} variant="outlined">
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>Role</TableCell>
              <TableCell>Person</TableCell>
              <TableCell>Job title</TableCell>
              <TableCell>Email</TableCell>
              <TableCell>Phone</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {(Object.keys(CONTACT_ROLE_LABELS) as ContactRole[]).map((role) => {
              const person = holder(role)
              return (
                <TableRow key={role}>
                  <TableCell>{CONTACT_ROLE_LABELS[role]}</TableCell>
                  {person ? (
                    <>
                      <TableCell>{person.name ?? 'Main contact'}</TableCell>
                      <TableCell>{person.jobTitle ?? '—'}</TableCell>
                      <TableCell>{person.email ?? '—'}</TableCell>
                      <TableCell>{person.phone ?? '—'}</TableCell>
                    </>
                  ) : (
                    <TableCell colSpan={4} sx={{ color: 'warning.main' }}>
                      Nobody yet
                    </TableCell>
                  )}
                </TableRow>
              )
            })}
          </TableBody>
        </Table>
      </TableContainer>
      {editing && <ContactsDialog company={company} current={data} onClose={() => setEditing(false)} />}
    </Stack>
  )
}
