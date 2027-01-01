import { Field, FieldError, FieldLabel } from "@yak-ops/yak-ui";
import type { ReactNode } from "react";

export function FormRow({
  label,
  required = false,
  error,
  children,
}: {
  label: ReactNode;
  required?: boolean;
  error?: string | null;
  children: ReactNode;
}) {
  return (
    <Field
      className="grid grid-cols-[104px_minmax(0,1fr)] items-start !gap-3"
      invalid={Boolean(error)}
    >
      <FieldLabel required={required} className="pt-1.5">
        {label}
      </FieldLabel>
      <div className="min-w-0 space-y-1">
        {children}
        {error ? <FieldError match>{error}</FieldError> : null}
      </div>
    </Field>
  );
}
