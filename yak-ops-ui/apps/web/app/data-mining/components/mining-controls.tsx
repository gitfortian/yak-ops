import { parseDateTime as parseWallTime } from "@internationalized/date";
import {
  Calendar,
  type CalendarDateTime,
  DateField,
  DateI18nProvider,
  DatePicker,
  Select,
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectItemText,
  SelectTrigger,
  SelectValue,
} from "@yak-ops/yak-ui";

const EMPTY_OPTION = "__MINING_EMPTY__";

export function MiningSelect({
  value,
  options,
  onChange,
  placeholder,
  emptyOptionLabel,
  disabled = false,
  className,
  ariaLabel,
}: {
  value: string;
  options: Record<string, string>;
  onChange: (value: string) => void;
  placeholder?: string;
  emptyOptionLabel?: string;
  disabled?: boolean;
  className?: string;
  ariaLabel?: string;
}) {
  const items = emptyOptionLabel ? { [EMPTY_OPTION]: emptyOptionLabel, ...options } : options;
  const selectValue = value || (emptyOptionLabel ? EMPTY_OPTION : null);
  return (
    <Select<string>
      size="small"
      disabled={disabled}
      items={items}
      value={selectValue}
      onValueChange={(next) => onChange(next === EMPTY_OPTION ? "" : (next ?? ""))}
    >
      <SelectTrigger variant="outlined" className={className} aria-label={ariaLabel}>
        <SelectValue placeholder={placeholder} />
      </SelectTrigger>
      <SelectContent>
        {Object.entries(items).map(([key, label]) => (
          <SelectItem key={key} value={key}>
            <SelectItemText>{label}</SelectItemText>
            <SelectItemIndicator />
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
}

function parseDateTimeValue(value: string): CalendarDateTime | null {
  if (!value) return null;
  try {
    return parseWallTime(value.replace(" ", "T"));
  } catch {
    return null;
  }
}

function normalizeDateTimeValue(value: CalendarDateTime) {
  const text = value.toString();
  return text.length === 16 ? `${text}:00` : text.slice(0, 19);
}

export function MiningDateTimePicker({
  label,
  value,
  onChange,
  granularity = "second",
  disabled = false,
  className,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  granularity?: "minute" | "second";
  disabled?: boolean;
  className?: string;
}) {
  return (
    <DateI18nProvider locale="zh-CN">
      <DatePicker<CalendarDateTime>
        aria-label={label}
        granularity={granularity}
        value={parseDateTimeValue(value)}
        isDisabled={disabled}
        onChange={(next) => onChange(next ? normalizeDateTimeValue(next) : "")}
        className={className}
      >
        <DateField.Group fullWidth variant="outlined">
          <DateField.Input className="min-w-0 px-2">
            {(segment) => <DateField.Segment segment={segment} />}
          </DateField.Input>
          <DateField.Suffix>
            <DatePicker.Trigger aria-label={`选择${label}`}>
              <DatePicker.TriggerIndicator />
            </DatePicker.Trigger>
          </DateField.Suffix>
        </DateField.Group>
        <DatePicker.Popover className="w-auto">
          <Calendar aria-label={label} firstDayOfWeek="mon">
            <Calendar.Header>
              <Calendar.NavButton slot="previous" aria-label="上个月" />
              <Calendar.Heading />
              <Calendar.NavButton slot="next" aria-label="下个月" />
            </Calendar.Header>
            <Calendar.Grid>
              <Calendar.GridHeader>
                {(day) => <Calendar.HeaderCell>{day}</Calendar.HeaderCell>}
              </Calendar.GridHeader>
              <Calendar.GridBody>{(date) => <Calendar.Cell date={date} />}</Calendar.GridBody>
            </Calendar.Grid>
          </Calendar>
        </DatePicker.Popover>
      </DatePicker>
    </DateI18nProvider>
  );
}
