import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import {
  Alert, Box, Button, Card, CardContent, Container, FormControlLabel, MenuItem, Radio, RadioGroup, Stack, TextField, Typography,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import { api, formatDate, formatDateTime, uploadForm } from '../../api/client';
import { ErrorAlert, Loading } from '../../components/common';
import { useInstitution } from '../../components/InstitutionContext';

// b447: a parent asks a school for a place for a child: no account, no index number; the school replies by SMS
interface Info { school: boolean; open: boolean; academicYear?: string; closesOn?: string; note?: string; classes: { id: number; code: string; name: string }[] }
interface Submitted { referenceNo: string; childName: string; className: string }
interface Status { referenceNo: string; childName: string; className: string; status: string; assessmentAt?: string; note?: string }

const RELATIONS = ['Mother', 'Father', 'Guardian', 'Grandparent', 'Other relative'];
const DOCS: { key: 'birthCertificate' | 'transferLetter' | 'schoolReport' | 'photo'; label: string; help: string }[] = [
  { key: 'birthCertificate', label: 'Birth certificate', help: 'A photo or scan of the child\'s birth certificate' },
  { key: 'transferLetter', label: 'Transfer letter', help: 'For a child coming from another school' },
  { key: 'schoolReport', label: 'Latest school report', help: 'For a child coming from another school' },
  { key: 'photo', label: 'Passport photo of the child', help: 'Optional' },
];
const STATUS_TEXT: Record<string, string> = {
  SUBMITTED: 'Received: the school will reply by SMS.',
  OFFERED: 'A place is offered.',
  WAITLISTED: 'On the waiting list: the school will tell you by SMS if a place opens.',
  DECLINED: 'There is no place this time.',
  WITHDRAWN: 'Withdrawn.',
  ENROLLED: 'Enrolled: see fees and reports on the family portal with your phone.',
};

const blank = {
  firstName: '', middleName: '', surname: '', sex: '', dateOfBirth: '', classId: '', previousSchool: '', previousCentreNo: '', previousClass: '',
  needs: '', parentName: '', parentRelation: '', parentPhone: '', parentEmail: '', parentOccupation: '', region: '', district: '', street: '',
  otherContactName: '', otherContactPhone: '', message: '',
};

export default function EnrolPage() {
  const inst = useInstitution();
  const info = useQuery({ queryKey: ['public', 'enrolment'], queryFn: () => api<Info>('/api/public/enrolment') });
  const [f, setF] = useState(blank);
  const [files, setFiles] = useState<Partial<Record<(typeof DOCS)[number]['key'], File>>>({});
  const [fileError, setFileError] = useState<string | null>(null);
  const set = (k: keyof typeof blank) => (e: { target: { value: string } }) => setF({ ...f, [k]: e.target.value });
  const send = useMutation({
    mutationFn: () => {
      const form = new FormData();
      form.append('request', new Blob([JSON.stringify({ ...f, classId: f.classId ? Number(f.classId) : null, dateOfBirth: f.dateOfBirth || null })],
        { type: 'application/json' }));
      for (const d of DOCS) if (files[d.key]) form.append(d.key, files[d.key]!);
      return uploadForm<Submitted>('/api/public/enrolment', 'applicant', form, 'POST');
    },
    onSuccess: () => window.scrollTo({ top: 0, behavior: 'smooth' }),
  });
  const pick = (key: (typeof DOCS)[number]['key']) => (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    setFileError(null);
    if (!file) return;
    if (file.size > 5 * 1024 * 1024) { setFileError(`${file.name} is over 5 MB: send a smaller photo or scan.`); return; }
    if (!['application/pdf', 'image/jpeg', 'image/png'].includes(file.type)) { setFileError(`${file.name}: send a PDF or a photo (JPEG or PNG).`); return; }
    setFiles({ ...files, [key]: file });
  };
  const ready = f.firstName && f.surname && f.sex && f.dateOfBirth && f.classId && f.parentName && f.parentRelation && f.parentPhone;

  return (
    <Container maxWidth="md" sx={{ py: 4 }}>
      <Typography variant="h4" component="h1" fontWeight={700}>A place for your child</Typography>
      <Typography color="text.secondary" sx={{ mt: 0.5, mb: 3 }}>
        {inst.name}{info.data?.academicYear ? ` · school year ${info.data.academicYear}` : ''}. Fill in the form; the school replies to your phone by SMS.
      </Typography>
      {info.isLoading && <Loading />}
      <ErrorAlert error={info.error} onRetry={() => info.refetch()} />

      {send.data ? (
        <Card sx={{ mb: 3 }}><CardContent>
          <Stack direction="row" spacing={1.5} alignItems="center">
            <CheckCircleIcon color="success" fontSize="large" />
            <Box>
              <Typography variant="h6">Request sent</Typography>
              <Typography>The school received your request for {send.data.childName} in {send.data.className}.</Typography>
              <Typography sx={{ mt: 1 }}>Your reference: <b style={{ fontFamily: 'monospace' }}>{send.data.referenceNo}</b>. Keep it: an SMS with it is on its way.</Typography>
            </Box>
          </Stack>
          <Stack direction="row" spacing={1.5} sx={{ mt: 2 }}>
            <Button variant="outlined" onClick={() => { send.reset(); setF({ ...blank, parentName: f.parentName, parentRelation: f.parentRelation, parentPhone: f.parentPhone,
              parentEmail: f.parentEmail, parentOccupation: f.parentOccupation, region: f.region, district: f.district, street: f.street }); setFiles({}); }}>
              Another child
            </Button>
            <Button component={RouterLink} to="/">Back to the school's page</Button>
          </Stack>
        </CardContent></Card>
      ) : info.data && !info.data.open ? (
        <Alert severity="info" sx={{ mb: 3 }}>
          {info.data.school ? 'The school is not taking requests for places at the moment. Talk to the school about a place for your child.'
            : 'This page is for schools.'}
        </Alert>
      ) : info.data && (
        <>
          {(info.data.note || info.data.closesOn) && (
            <Alert severity="info" sx={{ mb: 3 }}>
              {info.data.note}{info.data.note && info.data.closesOn ? ' ' : ''}{info.data.closesOn && <>Requests close on {formatDate(info.data.closesOn)}.</>}
            </Alert>
          )}
          <Card sx={{ mb: 2 }}><CardContent>
            <Typography variant="h6" gutterBottom>The child</Typography>
            <Grid container spacing={2}>
              <Grid size={{ xs: 12, sm: 4 }}><TextField label="First name" required fullWidth value={f.firstName} onChange={set('firstName')} /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><TextField label="Middle name" fullWidth value={f.middleName} onChange={set('middleName')} /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><TextField label="Surname" required fullWidth value={f.surname} onChange={set('surname')} /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}>
                <RadioGroup row value={f.sex} onChange={set('sex')}>
                  <FormControlLabel value="F" control={<Radio />} label="Girl" />
                  <FormControlLabel value="M" control={<Radio />} label="Boy" />
                </RadioGroup>
              </Grid>
              <Grid size={{ xs: 12, sm: 4 }}>
                <TextField label="Date of birth" type="date" required fullWidth value={f.dateOfBirth} onChange={set('dateOfBirth')}
                  helperText="As on the birth certificate" slotProps={{ inputLabel: { shrink: true } }} />
              </Grid>
              <Grid size={{ xs: 12, sm: 4 }}>
                <TextField select label="Class" required fullWidth value={f.classId} onChange={set('classId')}>
                  {info.data.classes.map((c) => <MenuItem key={c.id} value={String(c.id)}>{c.name}</MenuItem>)}
                </TextField>
              </Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Previous school (for a transfer)" fullWidth value={f.previousSchool} onChange={set('previousSchool')} /></Grid>
              <Grid size={{ xs: 6, sm: 3 }}><TextField label="Its NECTA number" fullWidth value={f.previousCentreNo} onChange={set('previousCentreNo')} placeholder="PS1604098" /></Grid>
              <Grid size={{ xs: 6, sm: 3 }}><TextField label="Class there" fullWidth value={f.previousClass} onChange={set('previousClass')} /></Grid>
              <Grid size={12}><TextField label="Health or special needs the school should know (optional)" fullWidth value={f.needs} onChange={set('needs')}
                slotProps={{ htmlInput: { maxLength: 500 } }} /></Grid>
            </Grid>
          </CardContent></Card>

          <Card sx={{ mb: 2 }}><CardContent>
            <Typography variant="h6" gutterBottom>You, the parent or guardian</Typography>
            <Grid container spacing={2}>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Your full name" required fullWidth value={f.parentName} onChange={set('parentName')} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}>
                <TextField select label="You are the child's" required fullWidth value={f.parentRelation} onChange={set('parentRelation')}>
                  {RELATIONS.map((r) => <MenuItem key={r} value={r}>{r}</MenuItem>)}
                </TextField>
              </Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Mobile number" required fullWidth value={f.parentPhone} onChange={set('parentPhone')}
                placeholder="0712 345 678" helperText="The school's replies come here by SMS" /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Email (optional)" fullWidth value={f.parentEmail} onChange={set('parentEmail')} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Occupation (optional)" fullWidth value={f.parentOccupation} onChange={set('parentOccupation')} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Region" fullWidth value={f.region} onChange={set('region')} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="District" fullWidth value={f.district} onChange={set('district')} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Street or village" fullWidth value={f.street} onChange={set('street')} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Another contact's name (optional)" fullWidth value={f.otherContactName} onChange={set('otherContactName')} /></Grid>
              <Grid size={{ xs: 12, sm: 6 }}><TextField label="Another contact's mobile (optional)" fullWidth value={f.otherContactPhone} onChange={set('otherContactPhone')} /></Grid>
            </Grid>
          </CardContent></Card>

          <Card sx={{ mb: 2 }}><CardContent>
            <Typography variant="h6" gutterBottom>Documents</Typography>
            <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>A PDF or a clear photo, up to 5 MB each. If you do not have them now, bring them to the school.</Typography>
            <Stack spacing={1.5}>
              {DOCS.map((d) => (
                <Stack key={d.key} direction={{ xs: 'column', sm: 'row' }} spacing={1.5} alignItems={{ sm: 'center' }}>
                  <Button variant="outlined" component="label" sx={{ minWidth: 240 }}>
                    {d.label}
                    <input hidden type="file" accept="application/pdf,image/jpeg,image/png" onChange={pick(d.key)} />
                  </Button>
                  <Typography variant="body2" color={files[d.key] ? 'success.main' : 'text.secondary'}>{files[d.key] ? files[d.key]!.name : d.help}</Typography>
                </Stack>
              ))}
            </Stack>
            {fileError && <Alert severity="warning" sx={{ mt: 1.5 }}>{fileError}</Alert>}
          </CardContent></Card>

          <Card sx={{ mb: 2 }}><CardContent>
            <TextField label="Anything else the school should know (optional)" fullWidth multiline minRows={2} value={f.message} onChange={set('message')}
              slotProps={{ htmlInput: { maxLength: 1000 } }} />
          </CardContent></Card>
          <ErrorAlert error={send.error} />
          <Button variant="contained" size="large" disabled={!ready || send.isPending} onClick={() => send.mutate()} sx={{ mb: 4 }}>
            {send.isPending ? 'Sending…' : 'Send the request'}
          </Button>
        </>
      )}
      <CheckRequest />
    </Container>
  );
}

function CheckRequest() {
  const [reference, setReference] = useState('');
  const [phone, setPhone] = useState('');
  const check = useMutation({ mutationFn: () => api<Status>(`/api/public/enrolment/status?${new URLSearchParams({ reference: reference.trim(), phone: phone.trim() })}`) });
  return (
    <Card variant="outlined"><CardContent>
      <Typography variant="h6" gutterBottom>Check a request you sent</Typography>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1.5}>
        <TextField size="small" label="Reference" value={reference} onChange={(e) => setReference(e.target.value)} placeholder="CAVENDISH/ENR/2027/00012" />
        <TextField size="small" label="The mobile number you gave" value={phone} onChange={(e) => setPhone(e.target.value)} />
        <Button variant="outlined" disabled={!reference.trim() || !phone.trim() || check.isPending} onClick={() => check.mutate()}>Check</Button>
      </Stack>
      <ErrorAlert error={check.error} />
      {check.data && (
        <Alert severity={check.data.status === 'DECLINED' ? 'warning' : check.data.status === 'SUBMITTED' ? 'info' : 'success'} sx={{ mt: 1.5 }}>
          <b>{check.data.childName}</b>, {check.data.className}: {STATUS_TEXT[check.data.status] ?? check.data.status}
          {check.data.assessmentAt && <> Assessment: {formatDateTime(check.data.assessmentAt)}.</>}
          {check.data.note && <> {check.data.note}</>}
        </Alert>
      )}
    </CardContent></Card>
  );
}
