import { List, ListRow, Checkbox, Spacing, TextField, Paragraph } from '@toss/tds-mobile';
import { adaptive } from '@toss/tds-colors';
import { css } from '@emotion/react';
import { spacing } from '../../styles/tokens';
import { timeInputsRowStyle, timeFieldStyle, timeInputWidthStyle, timeLabelStyle } from '../../styles/common';
import { RECORD_EVENTS } from '../../constants/workout';
import type { StepProps } from './types';

export default function StepRecentRecord({ formData, updateFormData }: StepProps) {
  const hasRecord = formData.hasRecentRecord;

  return (
    <div css={containerStyle}>
      {/* 종목 선택 — 탭하면 기록 있음으로 전환 */}
      <List>
        {RECORD_EVENTS.map((ev) => (
          <ListRow
            key={ev.value}
            role="checkbox"
            aria-checked={hasRecord && formData.recentRaceEvent === ev.value}
            onClick={() => updateFormData({ recentRaceEvent: ev.value, hasRecentRecord: true })}
            contents={
              <ListRow.Texts
                type="1RowTypeA"
                top={ev.label}
                topProps={{ color: adaptive.grey700 }}
              />
            }
            right={<Checkbox.Line size={24} checked={hasRecord && formData.recentRaceEvent === ev.value} />}
            verticalPadding="large"
          />
        ))}
      </List>

      {hasRecord && (
        <div css={sectionStyle}>
          <Spacing size={spacing.lg} />
          <Paragraph typography="st7" color="secondary">완주 기록</Paragraph>
          <Spacing size={spacing.sm} />
          <div css={timeInputsRowStyle}>
            <div css={timeFieldStyle}>
              <TextField
                variant="box"
                type="number"
                value={formData.recentRaceHours}
                onChange={(e) => updateFormData({ recentRaceHours: e.target.value })}
                css={timeInputWidthStyle}
              />
              <span css={timeLabelStyle}>시간</span>
            </div>
            <div css={timeFieldStyle}>
              <TextField
                variant="box"
                type="number"
                value={formData.recentRaceMinutes}
                onChange={(e) => updateFormData({ recentRaceMinutes: e.target.value })}
                css={timeInputWidthStyle}
              />
              <span css={timeLabelStyle}>분</span>
            </div>
            <div css={timeFieldStyle}>
              <TextField
                variant="box"
                type="number"
                value={formData.recentRaceSeconds}
                onChange={(e) => updateFormData({ recentRaceSeconds: e.target.value })}
                css={timeInputWidthStyle}
              />
              <span css={timeLabelStyle}>초</span>
            </div>
          </div>
        </div>
      )}

      <Spacing size={spacing.lg} />
      <ListRow
        role="checkbox"
        aria-checked={!hasRecord}
        onClick={() => updateFormData({ hasRecentRecord: !hasRecord })}
        contents={
          <ListRow.Texts
            type="1RowTypeA"
            top="최근 기록이 없어요"
            topProps={{ color: adaptive.grey600 }}
          />
        }
        right={<Checkbox.Line size={24} checked={!hasRecord} />}
        verticalPadding="large"
      />
      {!hasRecord && (
        <div css={noticeStyle}>
          <Paragraph typography="st7" color="secondary">
            목표 기록을 기준으로 훈련 페이스를 계산해요. 최근 기록을 입력하면 지금 실력에 맞는 더 정확한 페이스를 받을 수 있어요.
          </Paragraph>
        </div>
      )}
    </div>
  );
}

const containerStyle = css`
  padding-top: ${spacing.sm}px;
`;

const sectionStyle = css`
  padding: 0 ${spacing.md}px;
`;

const noticeStyle = css`
  padding: ${spacing.sm}px ${spacing.md}px 0;
`;
