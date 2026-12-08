// Appointments page: search doctors by specialty/name, pick a date + slot, book via dialog,
// and manage upcoming/past appointments (cancel, reschedule).
import { useMemo, useState } from 'react';
import dayjs from 'dayjs';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Avatar,
  Box,
  Button,
  Card,
  CardContent,
  CardHeader,
  Chip,
  Grid,
  InputAdornment,
  List,
  ListItemAvatar,
  ListItemButton,
  ListItemText,
  MenuItem,
  Rating,
  Stack,
  Tab,
  Tabs,
  TextField,
  Typography,
} from '@mui/material';
import SearchIcon from '@mui/icons-material/Search';
import VideocamOutlinedIcon from '@mui/icons-material/VideocamOutlined';
import PlaceOutlinedIcon from '@mui/icons-material/PlaceOutlined';
import EventBusyOutlinedIcon from '@mui/icons-material/EventBusyOutlined';
import { doctorsApi } from '../api/doctorsApi';
import { appointmentsApi } from '../api/appointmentsApi';
import PageHeader from '../components/common/PageHeader';
import LoadingState from '../components/common/LoadingState';
import EmptyState from '../components/common/EmptyState';
import ErrorState from '../components/common/ErrorState';
import ConfirmDialog from '../components/common/ConfirmDialog';
import SlotGrid from '../components/appointments/SlotGrid';
import BookingDialog from '../components/appointments/BookingDialog';
import RescheduleDialog from '../components/appointments/RescheduleDialog';
import { queryKeys } from '../hooks/queryKeys';
import { useDebounce } from '../hooks/useDebounce';
import { useNotify } from '../hooks/useNotify';
import { useDocumentTitle } from '../hooks/useDocumentTitle';
import { APPOINTMENT_STATUS_COLORS, SPECIALTIES } from '../utils/constants';
import { formatCurrency, formatDateTime, humanize, initials } from '../utils/formatters';

function AppointmentRow({ appt, onCancel, onReschedule }) {
  const canModify = appt.status === 'SCHEDULED' && dayjs(appt.startTime).isAfter(dayjs());
  return (
    <Card variant="outlined" sx={{ mb: 1.5 }}>
      <CardContent sx={{ display: 'flex', flexDirection: { xs: 'column', sm: 'row' }, gap: 2, alignItems: { sm: 'center' } }}>
        <Avatar sx={{ bgcolor: 'primary.main' }}>{initials(appt.doctorName)}</Avatar>
        <Box sx={{ flexGrow: 1, minWidth: 0 }}>
          <Typography variant="subtitle1">{appt.doctorName}</Typography>
          <Typography variant="body2" color="text.secondary">
            {appt.specialty} · {formatDateTime(appt.startTime)}
          </Typography>
          {appt.reason && (
            <Typography variant="body2" sx={{ mt: 0.5 }} noWrap>
              {appt.reason}
            </Typography>
          )}
        </Box>
        <Stack direction="row" spacing={1} sx={{ alignItems: 'center', flexWrap: 'wrap' }} useFlexGap>
          <Chip
            size="small"
            variant="outlined"
            icon={appt.type === 'VIDEO' ? <VideocamOutlinedIcon /> : <PlaceOutlinedIcon />}
            label={humanize(appt.type)}
          />
          <Chip size="small" label={humanize(appt.status)} color={APPOINTMENT_STATUS_COLORS[appt.status] || 'default'} />
          {canModify && (
            <>
              <Button size="small" onClick={() => onReschedule(appt)}>
                Reschedule
              </Button>
              <Button size="small" color="error" onClick={() => onCancel(appt)}>
                Cancel
              </Button>
            </>
          )}
        </Stack>
      </CardContent>
    </Card>
  );
}

export default function AppointmentsPage() {
  useDocumentTitle('Appointments');
  const queryClient = useQueryClient();
  const notify = useNotify();
  const [specialty, setSpecialty] = useState('');
  const [search, setSearch] = useState('');
  const debouncedSearch = useDebounce(search);
  const [doctor, setDoctor] = useState(null);
  const [date, setDate] = useState(dayjs().add(1, 'day').format('YYYY-MM-DD'));
  const [slot, setSlot] = useState(null);
  const [tab, setTab] = useState('upcoming');
  const [toCancel, setToCancel] = useState(null);
  const [toReschedule, setToReschedule] = useState(null);

  const doctorsQuery = useQuery({ queryKey: queryKeys.doctors(specialty), queryFn: () => doctorsApi.list(specialty || undefined) });
  const appointmentsQuery = useQuery({ queryKey: queryKeys.appointments, queryFn: () => appointmentsApi.list() });

  const doctors = useMemo(() => {
    const term = debouncedSearch.trim().toLowerCase();
    return (doctorsQuery.data || []).filter((d) => !term || d.fullName?.toLowerCase().includes(term));
  }, [doctorsQuery.data, debouncedSearch]);

  const { upcoming, past } = useMemo(() => {
    const now = dayjs();
    const all = appointmentsQuery.data || [];
    const up = all
      .filter((a) => a.status === 'SCHEDULED' && dayjs(a.startTime).isAfter(now))
      .sort((a, b) => dayjs(a.startTime).diff(dayjs(b.startTime)));
    const ps = all.filter((a) => !up.includes(a)).sort((a, b) => dayjs(b.startTime).diff(dayjs(a.startTime)));
    return { upcoming: up, past: ps };
  }, [appointmentsQuery.data]);

  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: queryKeys.appointments });
    queryClient.invalidateQueries({ queryKey: ['doctors'] });
    queryClient.invalidateQueries({ queryKey: queryKeys.dashboard });
  };

  const bookMutation = useMutation({
    mutationFn: ({ type, reason }) => appointmentsApi.book({ doctorId: doctor.id, startTime: slot.startTime, reason, type }),
    onSuccess: () => {
      notify.success('Appointment booked');
      setSlot(null);
      setTab('upcoming');
      invalidate();
    },
    onError: (err) => notify.error(err, 'Booking failed'),
  });

  const cancelMutation = useMutation({
    mutationFn: (id) => appointmentsApi.cancel(id),
    onSuccess: () => {
      notify.success('Appointment cancelled');
      setToCancel(null);
      invalidate();
    },
    onError: (err) => notify.error(err),
  });

  const rescheduleMutation = useMutation({
    mutationFn: ({ id, startTime }) => appointmentsApi.reschedule(id, startTime),
    onSuccess: () => {
      notify.success('Appointment rescheduled');
      setToReschedule(null);
      invalidate();
    },
    onError: (err) => notify.error(err),
  });

  const list = tab === 'upcoming' ? upcoming : past;

  return (
    <Box>
      <PageHeader title="Appointments" subtitle="Find a specialist and book a time that works for you." />

      <Grid container spacing={2.5}>
        <Grid item xs={12} md={5}>
          <Card sx={{ height: '100%' }}>
            <CardHeader title="Find a doctor" titleTypographyProps={{ variant: 'h6' }} />
            <CardContent sx={{ pt: 0 }}>
              <Stack spacing={2}>
                <TextField select label="Specialty" value={specialty} onChange={(e) => { setSpecialty(e.target.value); setDoctor(null); setSlot(null); }}>
                  <MenuItem value="">All specialties</MenuItem>
                  {SPECIALTIES.map((s) => (
                    <MenuItem key={s} value={s}>
                      {s}
                    </MenuItem>
                  ))}
                </TextField>
                <TextField
                  label="Search by name"
                  value={search}
                  onChange={(e) => setSearch(e.target.value)}
                  InputProps={{ startAdornment: <InputAdornment position="start"><SearchIcon /></InputAdornment> }}
                />
                {doctorsQuery.isLoading && <LoadingState variant="skeleton" rows={3} />}
                {doctorsQuery.isError && <ErrorState error={doctorsQuery.error} onRetry={doctorsQuery.refetch} />}
                {doctorsQuery.isSuccess && doctors.length === 0 && <EmptyState compact title="No doctors found" />}
                <List aria-label="Doctors" sx={{ maxHeight: 420, overflowY: 'auto' }}>
                  {doctors.map((d) => (
                    <ListItemButton
                      key={d.id}
                      selected={doctor?.id === d.id}
                      onClick={() => {
                        setDoctor(d);
                        setSlot(null);
                      }}
                      sx={{ mx: 0, alignItems: 'flex-start' }}
                    >
                      <ListItemAvatar>
                        <Avatar sx={{ bgcolor: 'secondary.main' }}>{initials(d.fullName)}</Avatar>
                      </ListItemAvatar>
                      <ListItemText
                        primary={d.fullName}
                        secondaryTypographyProps={{ component: 'div' }}
                        secondary={
                          <>
                            <Typography variant="body2" color="text.secondary">
                              {d.specialty} · {d.qualification} · {d.yearsExperience} yrs
                            </Typography>
                            <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
                              <Rating value={Number(d.rating) || 0} precision={0.1} readOnly size="small" aria-label={`Rating ${d.rating}`} />
                              <Typography variant="caption">{formatCurrency(d.consultationFee)}</Typography>
                            </Stack>
                          </>
                        }
                      />
                    </ListItemButton>
                  ))}
                </List>
              </Stack>
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12} md={7}>
          <Card sx={{ height: '100%' }}>
            <CardHeader
              title="Choose a time"
              subheader={doctor ? `${doctor.fullName} · ${doctor.specialty}` : 'No doctor selected'}
              titleTypographyProps={{ variant: 'h6' }}
            />
            <CardContent sx={{ pt: 0 }}>
              <Stack spacing={2}>
                {doctor?.bio && (
                  <Typography variant="body2" color="text.secondary">
                    {doctor.bio}
                  </Typography>
                )}
                <TextField
                  label="Date"
                  type="date"
                  value={date}
                  onChange={(e) => {
                    setDate(e.target.value);
                    setSlot(null);
                  }}
                  InputLabelProps={{ shrink: true }}
                  inputProps={{ min: dayjs().format('YYYY-MM-DD') }}
                  sx={{ maxWidth: 240 }}
                />
                <SlotGrid doctorId={doctor?.id} date={date} selected={slot?.startTime} onSelect={setSlot} />
              </Stack>
            </CardContent>
          </Card>
        </Grid>

        <Grid item xs={12}>
          <Card>
            <Tabs value={tab} onChange={(_, v) => setTab(v)} aria-label="Appointment lists" sx={{ px: 2, borderBottom: 1, borderColor: 'divider' }}>
              <Tab value="upcoming" label={`Upcoming (${upcoming.length})`} />
              <Tab value="past" label={`Past & cancelled (${past.length})`} />
            </Tabs>
            <CardContent>
              {appointmentsQuery.isLoading && <LoadingState variant="skeleton" />}
              {appointmentsQuery.isError && <ErrorState error={appointmentsQuery.error} onRetry={appointmentsQuery.refetch} />}
              {appointmentsQuery.isSuccess && list.length === 0 && (
                <EmptyState compact icon={EventBusyOutlinedIcon} title={tab === 'upcoming' ? 'No upcoming appointments' : 'No past appointments'} />
              )}
              {list.map((a) => (
                <AppointmentRow key={a.id} appt={a} onCancel={setToCancel} onReschedule={setToReschedule} />
              ))}
            </CardContent>
          </Card>
        </Grid>
      </Grid>

      {slot && doctor && (
        <BookingDialog
          open
          doctor={doctor}
          slot={slot}
          loading={bookMutation.isPending}
          onClose={() => setSlot(null)}
          onConfirm={(payload) => bookMutation.mutate(payload)}
        />
      )}

      {toReschedule && (
        <RescheduleDialog
          open
          appointment={toReschedule}
          loading={rescheduleMutation.isPending}
          onClose={() => setToReschedule(null)}
          onConfirm={(startTime) => rescheduleMutation.mutate({ id: toReschedule.id, startTime })}
        />
      )}

      <ConfirmDialog
        open={Boolean(toCancel)}
        title="Cancel appointment?"
        message={toCancel ? `Your appointment with ${toCancel.doctorName} on ${formatDateTime(toCancel.startTime)} will be cancelled.` : ''}
        confirmLabel="Cancel appointment"
        cancelLabel="Keep"
        loading={cancelMutation.isPending}
        onConfirm={() => cancelMutation.mutate(toCancel.id)}
        onClose={() => setToCancel(null)}
      />
    </Box>
  );
}
