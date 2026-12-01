import { Alert, Box, LinearProgress, Link, Stack, Typography } from '@mui/material'
import { useState } from 'react'
import { Link as RouterLink, useParams } from 'react-router'
import { problemMessage } from '@/utils/problem'
import { TYPE_LABELS, useCompanyQuery } from '../companiesApi'
import { CompanyRowActions } from '../components/CompanyRowActions'
import { CompanyStatusCell } from '../components/CompanyStatusCell'
import { CompanyTabs } from '../components/CompanyTabs'

/** One company for ERGO: what it registered, what is still needed, and the same actions as its list row. */
export function CompanyDetailPage() {
  const id = Number(useParams().id)
  // currentData: while another company loads, the previous one's buttons must not be live for the wrong id
  const { currentData: company, isFetching, error } = useCompanyQuery(id)
  const [actionError, setActionError] = useState<unknown>(null)
  if (isFetching && !company) return <LinearProgress />
  if (!company) return <Alert severity="error">{problemMessage(error)}</Alert>
  const list = company.type === 'SUPPLIER' ? '/suppliers' : '/companies'

  return (
    <Stack spacing={2} key={company.id}>
      <Box>
        <Link component={RouterLink} to={list} variant="body2">
          ← {company.type === 'SUPPLIER' ? 'Suppliers' : 'Customers & suppliers'}
        </Link>
        <Typography variant="h5" component="h1">
          {company.profile.name}
        </Typography>
        <Typography color="text.secondary">
          {company.code} · {TYPE_LABELS[company.type]}
        </Typography>
      </Box>
      <CompanyStatusCell company={company} />
      <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap' }}>
        <CompanyRowActions company={company} onError={setActionError} />
      </Stack>
      {actionError != null && <Alert severity="error">{problemMessage(actionError)}</Alert>}
      <CompanyTabs company={company} />
    </Stack>
  )
}
