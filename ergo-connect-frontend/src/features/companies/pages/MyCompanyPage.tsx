import { Alert, Button, LinearProgress, Stack, Typography } from '@mui/material'
import { useState } from 'react'
import { problemMessage } from '../../../shared/problem'
import { useCompaniesQuery } from '../companiesApi'
import { CompanyDialog } from '../components/CompanyDialog'
import { CompanyTabs } from '../components/CompanyTabs'

// Customers and suppliers: their own company only (SRS §10.2/§10.3 RV). Edit only for roles with E rights.
export function MyCompanyPage() {
  const { data: companies = [], isLoading, error } = useCompaniesQuery()
  const [editing, setEditing] = useState(false)
  const company = companies[0]

  return (
    <Stack spacing={2} sx={{ maxWidth: 900 }}>
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
        <Typography variant="h5" component="h1">
          Company profile
        </Typography>
        {company?.actions.includes('EDIT') && (
          <Button variant="contained" onClick={() => setEditing(true)}>
            Edit
          </Button>
        )}
      </Stack>
      {isLoading && <LinearProgress />}
      {error && <Alert severity="error">{problemMessage(error)}</Alert>}
      {company && (
        <>
          <Typography color="text.secondary">
            {company.profile.name} · {company.code}
          </Typography>
          <CompanyTabs company={company} />
        </>
      )}
      {editing && company && <CompanyDialog company={company} onClose={() => setEditing(false)} />}
    </Stack>
  )
}
