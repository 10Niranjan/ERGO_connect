import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, TextField, Typography } from '@mui/material'
import { useState, type FormEvent } from 'react'
import { useMasterOptionsQuery } from '@/utils/masterData'
import { problemMessage } from '@/utils/problem'
import type { Company } from '../companiesApi'
import { FILE_KIND_LABELS, useAddRegistrationFileMutation, type FileInfo, type FileKind } from '../services/registrationApi'

/** Adds one file. A certificate carries its type, number, issuer and validity; an NDA the date it was signed. */
export function RegistrationFileDialog({ company, kinds, onClose }: { company: Company; kinds: FileKind[]; onClose: () => void }) {
  const [add, { isLoading, error }] = useAddRegistrationFileMutation()
  const { data: types = [] } = useMasterOptionsQuery('certificate-types')
  const [kind, setKind] = useState<FileKind>(kinds[0])
  const [file, setFile] = useState<File | null>(null)

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!file) return
    const form = new FormData(event.currentTarget)
    const text = (name: string) => String(form.get(name) ?? '').trim()
    const info: FileInfo = { kind }
    if (kind === 'CERTIFICATE') {
      info.certificateTypeId = Number(text('certificateTypeId'))
      info.certificateNo = text('certificateNo')
      info.issuedBy = text('issuedBy')
      info.validUntil = text('validUntil')
    }
    if (kind === 'NDA') info.signedOn = text('signedOn')
    try {
      await add({ companyId: company.id, info, file }).unwrap()
      onClose()
    } catch {
      // shown below
    }
  }

  const date = { inputLabel: { shrink: true } }
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="sm">
      <form onSubmit={handleSubmit}>
        <DialogTitle>Add a file</DialogTitle>
        <DialogContent sx={{ display: 'grid', gap: 2, pt: '8px !important' }}>
          <TextField select label="What" value={kind} onChange={(e) => setKind(e.target.value as FileKind)}>
            {kinds.map((k) => (
              <MenuItem key={k} value={k}>
                {FILE_KIND_LABELS[k]}
              </MenuItem>
            ))}
          </TextField>
          {kind === 'CERTIFICATE' && (
            <>
              <TextField name="certificateTypeId" select label="Certificate type" required defaultValue="">
                {types.map((t) => (
                  <MenuItem key={t.id} value={t.id}>
                    {t.name}
                  </MenuItem>
                ))}
              </TextField>
              <TextField name="certificateNo" label="Number" required slotProps={{ htmlInput: { maxLength: 100 } }} />
              <TextField name="issuedBy" label="Issued by" required slotProps={{ htmlInput: { maxLength: 200 } }} />
              <TextField name="validUntil" label="Valid until" type="date" required slotProps={date} />
            </>
          )}
          {kind === 'NDA' && <TextField name="signedOn" label="Date signed" type="date" required slotProps={date} />}
          <Button component="label" variant="outlined" sx={{ justifySelf: 'start' }}>
            Choose file
            <input hidden type="file" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
          </Button>
          <Typography variant="body2" color={file ? 'text.primary' : 'text.secondary'}>
            {file ? file.name : 'Required'}
          </Typography>
          {error && <Alert severity="error">{problemMessage(error)}</Alert>}
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" loading={isLoading} disabled={!file}>
            Add file
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  )
}
