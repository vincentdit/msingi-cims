import AddIcon from '@mui/icons-material/Add';
import ForumOutlinedIcon from '@mui/icons-material/ForumOutlined';
import HelpOutlineIcon from '@mui/icons-material/HelpOutline';
import ManageSearchOutlinedIcon from '@mui/icons-material/ManageSearchOutlined';
import QuizOutlinedIcon from '@mui/icons-material/QuizOutlined';
import SearchOffIcon from '@mui/icons-material/SearchOff';
import SendOutlinedIcon from '@mui/icons-material/SendOutlined';
import SupportAgentOutlinedIcon from '@mui/icons-material/SupportAgentOutlined';
import AutoAwesomeIcon from '@mui/icons-material/AutoAwesomeOutlined';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import SearchIcon from '@mui/icons-material/Search';
import ThumbDownIcon from '@mui/icons-material/ThumbDownOutlined';
import ThumbUpIcon from '@mui/icons-material/ThumbUpOutlined';
import {
  Accordion, AccordionDetails, AccordionSummary, Alert, Box, Button, Card, CardContent, Chip, InputAdornment, List, ListItemButton, MenuItem, Paper, Stack,
  TextField, Typography, alpha,
} from '@mui/material';
import Grid from '@mui/material/Grid2';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState, type ChangeEvent } from 'react';
import { api, download, formatDateTime, uploadForm, type Realm } from '../../api/client';
import { ErrorAlert, Loading } from '../common';
import { tr } from '../../locale/ui';
import { useGepg } from '../HowToPay';
import { CloseRequest, Conversation, FilePicker, ReplyBox, TicketStatusChip, messageForm } from './parts';
import type { AnswerHit, Article, Category, Suggestion, TicketRow, TicketView } from './types';
import { useTranslation } from 'react-i18next';

export type HelpMode = 'applicant' | 'student' | 'staff' | 'public';

interface GuestCreated { ticketNo: string; code: string; ticket: TicketView }

/**
 * Help for the people the institution serves: answers to common questions first, then their requests (raise one, follow the
 * conversation, reply with files, close it when solved). Without an account (mode "public") a request is made with a name and
 * mobile number and followed with its number and the code sent by SMS.
 */
export default function HelpCentre({ mode, intro, query }: { mode: HelpMode; intro?: string; query?: string }) {
  const { t } = useTranslation();
  const realm: Realm = mode === 'public' ? 'applicant' : mode;
  const base = mode === 'public' ? '/api/public/help' : '/api/help';
  const auth = mode === 'public' ? {} : { realm };
  const [openId, setOpenId] = useState<number | null>(null);
  const [asking, setAsking] = useState(false);
  const [guest, setGuest] = useState<{ ticketNo: string; code: string } | null>(null);
  const [created, setCreated] = useState<GuestCreated | null>(null);

  if (mode !== 'public' && openId != null) return <RequestDetail id={openId} realm={realm} onBack={() => setOpenId(null)} />;
  if (mode === 'public' && guest) return <GuestRequest access={guest} onBack={() => setGuest(null)} />;

  return (
    <Stack spacing={3}>
      {mode === 'student' && query === undefined && <Typography variant="h5" component="h1">{t('nav.help')}</Typography>}
      {intro && query === undefined && <Typography color="text.secondary">{intro}</Typography>}
      <Answers base={base} auth={auth} outside={query} />
      {mode === 'public' ? (
        <Grid container spacing={3}>
          <Grid size={{ xs: 12, md: 7 }}>
            {created ? (
              <Alert severity="success" ref={(el) => el?.scrollIntoView({ behavior: 'smooth', block: 'center' })} action={<Button color="inherit" onClick={() => { setGuest({ ticketNo: created.ticketNo, code: created.code }); setCreated(null); }}>Open it</Button>}>
                <Typography fontWeight={600}>We have received your request {created.ticketNo}.</Typography>
                <Typography variant="body2">Keep this code to follow it: <Box component="strong" sx={{ fontFamily: 'monospace', fontSize: 18, letterSpacing: 2 }}>{created.code}</Box></Typography>
                <Typography variant="body2">We have also sent the number and the code by SMS.</Typography>
                {created.ticket.suggestionOutcome === 'INSTANT' && <Typography variant="body2" fontWeight={600} sx={{ mt: 0.5 }}>We may already have the answer: open the request to read it.</Typography>}
              </Alert>
            ) : (
              <AskForm mode={mode} base={base} realm={realm} onDone={(r) => setCreated(r as GuestCreated)} />
            )}
          </Grid>
          <Grid size={{ xs: 12, md: 5 }}><FollowForm onOpen={setGuest} /></Grid>
        </Grid>
      ) : (
        <>
          <MyRequests realm={realm} onOpen={setOpenId} onAsk={() => setAsking(true)} />
          {asking && <AskForm mode={mode} base={base} realm={realm} onCancel={() => setAsking(false)}
            onDone={(r) => { setAsking(false); setOpenId((r as TicketView).ticket.id); }} />}
        </>
      )}
    </Stack>
  );
}

// ------------------------------------------------------------------ answers (knowledge base)

/** A card's heading: a round icon in the colour, the title, a line under it, and something on the right. */
export function SectionHead({ icon, title, sub, right }: { icon: JSX.Element; title: string; sub?: string; right?: JSX.Element }) {
  return (
    <Stack direction="row" spacing={1.5} alignItems="center" sx={{ mb: 2 }}>
      <Box sx={{ width: 44, height: 44, borderRadius: 2.5, bgcolor: (t) => alpha(t.palette.primary.main, 0.1), color: 'primary.main', display: 'grid', placeItems: 'center', flexShrink: 0 }}>{icon}</Box>
      <Box sx={{ flexGrow: 1, minWidth: 0 }}>
        <Typography variant="h6" sx={{ lineHeight: 1.25 }}>{title}</Typography>
        {sub && <Typography variant="body2" color="text.secondary">{sub}</Typography>}
      </Box>
      {right}
    </Stack>
  );
}

const cardSx = { borderRadius: 3 } as const;

function Answers({ base, auth, outside }: { base: string; auth: { realm?: Realm }; outside?: string }) {
  const gepg = useGepg();
  const [q, setQ] = useState('');
  const [query, setQuery] = useState('');
  const [topic, setTopic] = useState<string | null>(null);
  const typed = outside ?? q;
  useEffect(() => { const h = setTimeout(() => setQuery(typed), 300); return () => clearTimeout(h); }, [typed]);
  const list = useQuery({ queryKey: ['help', base, 'articles', query], queryFn: () => api<Article[]>(`${base}/articles?q=${encodeURIComponent(query)}`, auth) });
  const [voted, setVoted] = useState<Record<number, boolean>>({});
  const vote = useMutation({ mutationFn: ({ id, helpful }: { id: number; helpful: boolean }) => api(`${base}/articles/${id}/vote`, { ...auth, method: 'POST', body: { helpful } }),
    onSuccess: (_, v) => setVoted((x) => ({ ...x, [v.id]: v.helpful })) });
  const opened = (id: number) => { api(`${base}/articles/${id}`, auth).catch(() => undefined); };
  if (!list.data?.length && !query) return null;
  const topics = [...new Set((list.data ?? []).map((a) => a.categoryName).filter(Boolean) as string[])];
  const shown = (list.data ?? []).filter((a) => !topic || a.categoryName === topic);
  return (
    <Card sx={cardSx}>
      <CardContent sx={{ p: { xs: 2, sm: 3 } }}>
        <SectionHead icon={<QuizOutlinedIcon />} title="Answers to common questions"
          sub={query ? `${shown.length} ${shown.length === 1 ? 'answer' : 'answers'} for “${query}”` : 'The questions people ask most, answered by the college.'} />
        {outside === undefined && (
          <TextField fullWidth size="small" placeholder={gepg ? 'Search the answers, e.g. control number' : 'Search the answers, e.g. payment reference'} value={q} onChange={(e) => setQ(e.target.value)}
            InputProps={{ startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> }} inputProps={{ 'aria-label': tr('Search the answers') }} sx={{ mb: 1.5 }} />
        )}
        {topics.length > 1 && (
          <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap" sx={{ mb: 2 }}>
            <Chip label="All" color={topic ? 'default' : 'primary'} variant={topic ? 'outlined' : 'filled'} onClick={() => setTopic(null)} />
            {topics.map((c) => <Chip key={c} label={c} color={topic === c ? 'primary' : 'default'} variant={topic === c ? 'filled' : 'outlined'} onClick={() => setTopic(topic === c ? null : c)} />)}
          </Stack>
        )}
        {list.data?.length === 0 && (
          <Box sx={{ textAlign: 'center', py: 3, color: 'text.secondary' }}>
            <SearchOffIcon sx={{ fontSize: 36, opacity: 0.6 }} />
            <Typography>No answer matches. Ask us below and the right office will reply.</Typography>
          </Box>
        )}
        <Stack spacing={1}>
          {shown.map((a) => (
            <Accordion key={a.id} disableGutters elevation={0} onChange={(_, open) => open && opened(a.id)}
              sx={{ '&:before': { display: 'none' }, border: 1, borderColor: 'divider', borderRadius: '12px !important', overflow: 'hidden', transition: 'border-color .15s, box-shadow .15s',
                '&:hover': { borderColor: 'primary.light' }, '&.Mui-expanded': { borderColor: 'primary.main', boxShadow: (t) => `0 6px 20px ${alpha(t.palette.primary.main, 0.12)}` } }}>
              <AccordionSummary expandIcon={<ExpandMoreIcon />} sx={{ px: 2, '& .MuiAccordionSummary-content': { my: 1.5 } }}>
                <Stack direction="row" spacing={1.5} alignItems="center" sx={{ minWidth: 0 }}>
                  <HelpOutlineIcon color="primary" sx={{ flexShrink: 0 }} />
                  <Box sx={{ minWidth: 0 }}>
                    <Typography fontWeight={600}>{a.title}</Typography>
                    {a.categoryName && <Typography variant="caption" color="text.secondary">{a.categoryName}</Typography>}
                  </Box>
                </Stack>
              </AccordionSummary>
              <AccordionDetails sx={{ px: 2, pt: 0, pb: 2, pl: { sm: 6.5 } }}>
                <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', lineHeight: 1.7 }}>{a.body}</Typography>
                <Stack direction="row" spacing={1} alignItems="center" sx={{ mt: 1.5, pt: 1.5, borderTop: 1, borderColor: 'divider' }}>
                  {voted[a.id] !== undefined ? <Typography variant="caption" color="text.secondary">Thank you for telling us.</Typography> : (
                    <>
                      <Typography variant="caption" color="text.secondary">Did this help?</Typography>
                      <Button size="small" variant="outlined" startIcon={<ThumbUpIcon />} sx={{ borderRadius: 5 }} onClick={() => vote.mutate({ id: a.id, helpful: true })}>Yes</Button>
                      <Button size="small" variant="outlined" color="inherit" startIcon={<ThumbDownIcon />} sx={{ borderRadius: 5 }} onClick={() => vote.mutate({ id: a.id, helpful: false })}>No</Button>
                    </>
                  )}
                </Stack>
              </AccordionDetails>
            </Accordion>
          ))}
        </Stack>
      </CardContent>
    </Card>
  );
}

// ------------------------------------------------------------------ the person's own requests

function MyRequests({ realm, onOpen, onAsk }: { realm: Realm; onOpen: (id: number) => void; onAsk: () => void }) {
  const q = useQuery({ queryKey: ['help', realm, 'mine'], queryFn: () => api<TicketRow[]>('/api/help/tickets', { realm }) });
  return (
    <Card sx={cardSx}>
      <CardContent sx={{ p: { xs: 2, sm: 3 } }}>
        <SectionHead icon={<ForumOutlinedIcon />} title="My requests" sub="What you asked, and the college's replies."
          right={<Button variant="contained" startIcon={<AddIcon />} onClick={onAsk} sx={{ borderRadius: 2.5, flexShrink: 0 }}>Ask for help</Button>} />
        {q.isLoading ? <Loading /> : !q.data?.length ? (
          <Typography color="text.secondary">You have not asked for help yet. If the answers above do not help, ask us and the right office will reply.</Typography>
        ) : (
          <List disablePadding>
            {q.data.map((t) => (
              <ListItemButton key={t.id} divider onClick={() => onOpen(t.id)} sx={{ px: 1, alignItems: 'flex-start' }}>
                <Box sx={{ flexGrow: 1, minWidth: 0 }}>
                  <Typography fontWeight={600} sx={{ overflowWrap: 'anywhere' }}>{t.subject}</Typography>
                  <Typography variant="caption" color="text.secondary" component="div">
                    <Box component="span" sx={{ fontFamily: 'monospace' }}>{t.ticketNo}</Box> · {t.categoryName} · {formatDateTime(t.updatedAt)}
                  </Typography>
                </Box>
                <Box sx={{ ml: 1, flexShrink: 0 }}><TicketStatusChip status={t.status} /></Box>
              </ListItemButton>
            ))}
          </List>
        )}
        <ErrorAlert error={q.error} />
      </CardContent>
    </Card>
  );
}

function AskForm({ mode, base, realm, onDone, onCancel }: {
  mode: HelpMode; base: string; realm: Realm; onDone: (r: TicketView | GuestCreated) => void; onCancel?: () => void;
}) {
  const gepg = useGepg();
  const qc = useQueryClient();
  const categories = useQuery({ queryKey: ['help', base, 'categories'], queryFn: () => api<Category[]>(`${base}/categories`, mode === 'public' ? {} : { realm }) });
  const [f, setF] = useState({ name: '', phone: '', email: '', categoryId: '', subject: '', body: '' });
  const [files, setFiles] = useState<File[]>([]);
  const [picked, setPicked] = useState(false);      // the person chose the category themselves: the guess no longer changes it
  const [guessed, setGuessed] = useState<string>();
  const [solved, setSolved] = useState<AnswerHit | null>(null);
  const set = (k: keyof typeof f) => (e: ChangeEvent<HTMLInputElement>) => {
    if (k === 'categoryId') { setPicked(true); setGuessed(undefined); }
    setF({ ...f, [k]: e.target.value });
  };
  const chosen = categories.data?.find((c) => String(c.id) === f.categoryId);
  const auth = mode === 'public' ? {} : { realm };

  // while the person writes: answers that may already solve it, and where the request belongs
  const [draft, setDraft] = useState({ subject: '', body: '' });
  useEffect(() => {
    const h = setTimeout(() => setDraft({ subject: f.subject.trim(), body: f.body.trim() }), 700);
    return () => clearTimeout(h);
  }, [f.subject, f.body]);
  const enough = draft.subject.length + draft.body.length >= 12;
  const suggestion = useQuery({
    queryKey: ['help', base, 'suggest', draft], enabled: enough, staleTime: 60_000, placeholderData: (prev) => prev,
    queryFn: () => api<Suggestion>(`${base}/suggest`, { ...auth, method: 'POST', body: draft }),
  });
  const hints = enough ? suggestion.data : undefined;
  useEffect(() => {
    const g = hints?.category;
    if (!g || picked || !categories.data?.some((c) => c.id === g.id)) return;
    setF((x) => (x.categoryId === String(g.id) ? x : { ...x, categoryId: String(g.id) }));
    setGuessed(String(g.id));
  }, [hints, picked, categories.data]);
  const solvedIt = useMutation({
    mutationFn: (a: AnswerHit) => api(`${base}/suggest/solved`, { ...auth, method: 'POST', body: { articleId: a.id } }),
    onSuccess: (_, a) => setSolved(a),
  });
  const send = useMutation({
    mutationFn: () => {
      const form = messageForm(f.body, files, { categoryId: f.categoryId, subject: f.subject,
        ...(mode === 'public' ? { name: f.name, phone: f.phone, email: f.email } : {}) });
      return uploadForm<TicketView | GuestCreated>(`${base}/tickets`, realm, form, 'POST');
    },
    onSuccess: (r) => { qc.invalidateQueries({ queryKey: ['help', realm, 'mine'] }); onDone(r); },
  });
  const ready = f.categoryId && f.subject.trim().length >= 3 && f.body.trim() && (mode !== 'public' || (f.name.trim() && f.phone.trim()));
  if (solved) {
    return (
      <Card>
        <CardContent>
          <Alert severity="success" icon={<AutoAwesomeIcon />}>
            <Typography fontWeight={600}>{`Glad that solved it: “${solved.title}”.`}</Typography>
            <Typography variant="body2">There is no need to send a request. You can find this answer again under Answers to common questions.</Typography>
          </Alert>
          <Stack direction="row" spacing={1} justifyContent="flex-end" sx={{ mt: 2 }}>
            <Button onClick={() => setSolved(null)}>I still need to ask</Button>
            {onCancel && <Button variant="contained" onClick={onCancel}>Done</Button>}
          </Stack>
        </CardContent>
      </Card>
    );
  }
  return (
    <Card sx={{ ...cardSx, height: '100%' }}>
      <CardContent sx={{ p: { xs: 2, sm: 3 } }}>
        <SectionHead icon={<SupportAgentOutlinedIcon />} title="Ask for help"
          sub={mode === 'public' ? 'No account yet, or cannot sign in? Tell us what is wrong. We reply by SMS and on this page.'
            : 'Choose what it is about, so it goes straight to the office that can answer.'} />
        <Stack spacing={2}>
          {mode === 'public' && (
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField label="Your name" required value={f.name} onChange={set('name')} fullWidth inputProps={{ maxLength: 150 }} />
              <TextField label="Mobile number" required value={f.phone} onChange={set('phone')} fullWidth placeholder="0700 345 678" helperText="We send the request number and a code here" />
            </Stack>
          )}
          {mode === 'public' && <TextField label="Email (optional)" type="email" value={f.email} onChange={set('email')} inputProps={{ maxLength: 120 }} />}
          <TextField select label="What is it about?" required value={f.categoryId} onChange={set('categoryId')}
            helperText={chosen ? <>{guessed === f.categoryId && <><AutoAwesomeIcon sx={{ fontSize: 14, verticalAlign: '-2px', mr: 0.5 }} />{'We think it is about this; change it if not.'}{' · '}</>}{chosen.description}{chosen.description ? ' · ' : ''}{`We aim to reply within ${chosen.responseHours} hours`}</> : undefined}>
            {categories.data?.map((c) => <MenuItem key={c.id} value={String(c.id)}>{c.name}</MenuItem>)}
          </TextField>
          <TextField label="Subject" required value={f.subject} onChange={set('subject')} inputProps={{ maxLength: 200 }} placeholder={gepg ? 'e.g. My control number has not arrived' : 'e.g. My payment does not show'} />
          <TextField label="Describe the problem" required multiline minRows={4} value={f.body} onChange={set('body')} inputProps={{ maxLength: 5000 }}
            helperText="Say what you tried and what you see. Do not write your password." />
          {hints && hints.answers.length > 0 && (
            <SuggestedAnswers answers={hints.answers} busy={solvedIt.isPending} onSolved={(a) => solvedIt.mutate(a)} />
          )}
          <FilePicker files={files} onChange={setFiles} />
          <ErrorAlert error={send.error ?? categories.error} />
          <Stack direction="row" spacing={1} justifyContent="flex-end">
            {onCancel && <Button onClick={onCancel}>Cancel</Button>}
            <Button variant="contained" size="large" endIcon={<SendOutlinedIcon />} disabled={!ready || send.isPending} onClick={() => send.mutate()} sx={{ borderRadius: 2.5, fontWeight: 700 }}>Send request</Button>
          </Stack>
        </Stack>
      </CardContent>
    </Card>
  );
}

/** Published answers that match what the person is writing, shown before they send. */
function SuggestedAnswers({ answers, onSolved, busy }: { answers: AnswerHit[]; onSolved: (a: AnswerHit) => void; busy?: boolean }) {
  return (
    <Box role="region" aria-label={tr('Answers that may help')} sx={{ border: 1, borderColor: 'success.light', bgcolor: '#F1F8F4', borderRadius: 2, p: 1.5 }}>
      <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
        <AutoAwesomeIcon fontSize="small" color="success" />
        <Typography fontWeight={600}>These answers may help before you send</Typography>
      </Stack>
      {answers.map((a) => (
        <Accordion key={a.id} disableGutters variant="outlined" sx={{ '&:before': { display: 'none' }, mb: 0.75, borderRadius: 1 }}>
          <AccordionSummary expandIcon={<ExpandMoreIcon />}>
            <Stack spacing={0.25}>
              <Typography fontWeight={600}>{a.title}</Typography>
              {a.categoryName && <Typography variant="caption" color="text.secondary">{a.categoryName}</Typography>}
            </Stack>
          </AccordionSummary>
          <AccordionDetails>
            <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap' }}>{a.body}</Typography>
            <Button size="small" variant="contained" color="success" sx={{ mt: 1.5 }} disabled={busy} onClick={() => onSolved(a)}>This solved it</Button>
          </AccordionDetails>
        </Accordion>
      ))}
      <Typography variant="caption" color="text.secondary">Not what you need? Carry on and send your request.</Typography>
    </Box>
  );
}

/** The answer the assistant gave when the request was sent: did it solve the problem? */
function InstantAnswerCheck({ busy, onAnswer }: { busy?: boolean; onAnswer: (helpful: boolean) => void }) {
  return (
    <Paper variant="outlined" sx={{ p: 1.5, borderRadius: 2, borderColor: 'success.light' }}>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }}>
        <Typography sx={{ flexGrow: 1 }}>Did the suggested answer solve your problem?</Typography>
        <Button variant="contained" color="success" disabled={busy} onClick={() => onAnswer(true)}>Yes, close my request</Button>
        <Button variant="outlined" disabled={busy} onClick={() => onAnswer(false)}>No, I still need help</Button>
      </Stack>
      <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 0.5 }}>Either way, the office can still read your request.</Typography>
    </Paper>
  );
}

function TicketHeader({ v, onBack, back = 'All my requests' }: { v: TicketView; onBack: () => void; back?: string }) {
  const t = v.ticket;
  return (
    <Box>
      <Button startIcon={<ArrowBackIcon />} onClick={onBack} sx={{ mb: 1 }}>{back}</Button>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }} justifyContent="space-between">
        <Box>
          <Typography variant="h6">{t.subject}</Typography>
          <Typography variant="body2" color="text.secondary"><Box component="span" sx={{ fontFamily: 'monospace' }}>{t.ticketNo}</Box> · {t.categoryName} · {formatDateTime(t.createdAt)}</Typography>
        </Box>
        <TicketStatusChip status={t.status} />
      </Stack>
      {t.status === 'WAITING' && <Alert severity="warning" sx={{ mt: 1.5 }}>The office is waiting for your reply.</Alert>}
      {t.status === 'RESOLVED' && v.canReply && <Alert severity="success" sx={{ mt: 1.5 }}>Marked resolved. If you still need help, reply within 7 days; otherwise close it.</Alert>}
    </Box>
  );
}

function RequestDetail({ id, realm, onBack }: { id: number; realm: Realm; onBack: () => void }) {
  const qc = useQueryClient();
  const key = ['help', realm, 'ticket', id];
  const q = useQuery({ queryKey: key, queryFn: () => api<TicketView>(`/api/help/tickets/${id}`, { realm }), refetchInterval: 60_000 });
  const done = (v: TicketView) => { qc.setQueryData(key, v); qc.invalidateQueries({ queryKey: ['help', realm, 'mine'] }); };
  const reply = useMutation({ mutationFn: ({ body, files }: { body: string; files: File[] }) => uploadForm<TicketView>(`/api/help/tickets/${id}/messages`, realm, messageForm(body, files), 'POST'), onSuccess: done });
  const close = useMutation({ mutationFn: (satisfied: boolean | null) => api<TicketView>(`/api/help/tickets/${id}/close`, { realm, method: 'POST', body: { satisfied } }), onSuccess: done });
  const verdict = useMutation({ mutationFn: (helpful: boolean) => api<TicketView>(`/api/help/tickets/${id}/assistant`, { realm, method: 'POST', body: { helpful } }), onSuccess: done });
  if (!q.data) return q.error ? <ErrorAlert error={q.error} /> : <Loading />;
  const v = q.data;
  return (
    <Stack spacing={2}>
      <TicketHeader v={v} onBack={onBack} />
      <Conversation messages={v.messages} ourSide="REQUESTER" onOpen={(a) => download(`/api/help/attachments/${a.id}`, realm, a.fileName)} />
      {v.suggestionOutcome === 'INSTANT' && v.canReply && <InstantAnswerCheck busy={verdict.isPending} onAnswer={(h) => verdict.mutate(h)} />}
      {v.canReply && <ReplyBox onSend={(body, files) => reply.mutateAsync({ body, files })} sending={reply.isPending} placeholder="Reply to the office" />}
      {v.canClose && v.suggestionOutcome !== 'INSTANT' && <CloseRequest busy={close.isPending} onClose={(s) => close.mutate(s)} />}
      {!v.canReply && v.ticket.status === 'CLOSED' && <Typography color="text.secondary">This request is closed. Ask again if you still need help.</Typography>}
      <ErrorAlert error={reply.error ?? close.error ?? verdict.error} />
    </Stack>
  );
}

// ------------------------------------------------------------------ without an account

function FollowForm({ onOpen }: { onOpen: (a: { ticketNo: string; code: string }) => void }) {
  const [ticketNo, setTicketNo] = useState('');
  const [code, setCode] = useState('');
  return (
    <Card sx={cardSx}>
      <CardContent sx={{ p: { xs: 2, sm: 3 } }}>
        <SectionHead icon={<ManageSearchOutlinedIcon />} title="Follow a request" sub="Enter the request number and the code from the SMS we sent you." />
        <Stack spacing={2}>
          <TextField label="Request number" value={ticketNo} onChange={(e) => setTicketNo(e.target.value)} placeholder="HD-2026-00042" />
          <TextField label="Your code" value={code} onChange={(e) => setCode(e.target.value)} inputProps={{ maxLength: 8, style: { fontFamily: 'monospace', letterSpacing: 2 } }} />
          <Button variant="outlined" size="large" fullWidth sx={{ borderRadius: 2.5, fontWeight: 700 }} disabled={!ticketNo.trim() || code.trim().length < 6}
            onClick={() => onOpen({ ticketNo: ticketNo.trim(), code: code.trim() })}>Open my request</Button>
        </Stack>
      </CardContent>
    </Card>
  );
}

function GuestRequest({ access, onBack }: { access: { ticketNo: string; code: string }; onBack: () => void }) {
  const qc = useQueryClient();
  const key = ['help', 'guest', access.ticketNo];
  const q = useQuery({ queryKey: key, retry: false, queryFn: () => api<TicketView>('/api/public/help/tickets/open', { method: 'POST', body: access }) });
  const reply = useMutation({
    mutationFn: ({ body, files }: { body: string; files: File[] }) =>
      uploadForm<TicketView>('/api/public/help/tickets/reply', 'applicant', messageForm(body, files, { ticketNo: access.ticketNo, code: access.code }), 'POST'),
    onSuccess: (v) => qc.setQueryData(key, v),
  });
  const close = useMutation({ mutationFn: (satisfied: boolean | null) => api<TicketView>('/api/public/help/tickets/close', { method: 'POST', body: { ...access, satisfied } }),
    onSuccess: (v) => qc.setQueryData(key, v) });
  const verdict = useMutation({ mutationFn: (helpful: boolean) => api<TicketView>('/api/public/help/tickets/assistant', { method: 'POST', body: { ...access, helpful } }),
    onSuccess: (v) => qc.setQueryData(key, v) });
  if (q.error) return <Stack spacing={2}><Box><Button startIcon={<ArrowBackIcon />} onClick={onBack}>Back</Button></Box><ErrorAlert error={q.error} /></Stack>;
  if (!q.data) return <Loading />;
  const v = q.data;
  return (
    <Stack spacing={2}>
      <TicketHeader v={v} onBack={onBack} back="Back" />
      <Conversation messages={v.messages} ourSide="REQUESTER"
        onOpen={(a) => download(`/api/public/help/tickets/attachments/${a.id}`, 'applicant', a.fileName, 'POST', access)} />
      {v.suggestionOutcome === 'INSTANT' && v.canReply && <InstantAnswerCheck busy={verdict.isPending} onAnswer={(h) => verdict.mutate(h)} />}
      {v.canReply && <ReplyBox onSend={(body, files) => reply.mutateAsync({ body, files })} sending={reply.isPending} placeholder="Reply to the office" />}
      {v.canClose && v.suggestionOutcome !== 'INSTANT' && <CloseRequest busy={close.isPending} onClose={(s) => close.mutate(s)} />}
      <ErrorAlert error={reply.error ?? close.error ?? verdict.error} />
      <Chip variant="outlined" label="Keep your request number and code private: anyone with both can read this conversation." sx={{ alignSelf: 'flex-start', height: 'auto', py: 0.5, '& .MuiChip-label': { whiteSpace: 'normal' } }} />
    </Stack>
  );
}
