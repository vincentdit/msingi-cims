import { Alert } from '@mui/material';
import { useInstitution } from './InstitutionContext';
import { usePublicImage } from './usePublicImage';

/**
 * The institution's sign-in look (b84), set on Administration › Institution: the page background (dark blue, its main colour or its
 * campus photo), a title instead of its name, and a message for staff and students.
 */
export function useSignInLook() {
  const inst = useInstitution();
  const b = inst.branding;
  const photo = usePublicImage(b.signInBackground === 'PHOTO' ? inst.campusPhoto?.url : null);
  const colour = b.primaryColor && /^#[0-9A-Fa-f]{6}$/.test(b.primaryColor) ? b.primaryColor : null;
  const background = b.signInBackground === 'PHOTO' && photo
    ? `linear-gradient(rgba(10,20,35,.55), rgba(10,20,35,.55)), url(${photo}) center / cover no-repeat fixed`
    : b.signInBackground === 'COLOUR' && colour ? colour : null;
  return { background, title: b.signInTitle || inst.shortName || inst.name, message: b.signInMessage || null };
}

/** The institution's message on a sign-in page, when it has one. */
export function SignInMessage({ sx }: { sx?: object }) {
  const { message } = useSignInLook();
  return message ? <Alert severity="info" icon={false} sx={{ whiteSpace: 'pre-line', ...sx }}>{message}</Alert> : null;
}
