export const WORKOUT_LABELS: Record<string, string> = {
  EASY: '이지런',
  AR: '에어로빅런',
  TEMPO: '템포런',
  INTERVAL: '인터벌',
  LONG: '롱런',
  REST: '휴식',
  RACE: '레이스',
  PACE_RUN: '페이스런',
  ACTIVE_RECOVERY: '회복 조깅',
  REPETITION: '질주',
  SUB_T: '서브T',
};

export const WORKOUT_COLORS: Record<string, string> = {
  ACTIVE_RECOVERY: '#78909C',
  EASY: '#4CAF50',
  AR: '#26A69A',
  REPETITION: '#AB47BC',
  TEMPO: '#FF9800',
  INTERVAL: '#F44336',
  LONG: '#2196F3',
  RACE: '#9C27B0',
  REST: '#9E9E9E',
  PACE_RUN: '#00BCD4',
  SUB_T: '#5C6BC0',
};

export const WORKOUT_SHORT: Record<string, string> = {
  EASY: '이지',
  AR: 'AR',
  TEMPO: '템포',
  INTERVAL: '인터벌',
  LONG: '롱런',
  REST: '휴식',
  RACE: '레이스',
  PACE_RUN: '페이스',
  ACTIVE_RECOVERY: '회복',
  REPETITION: '질주',
  SUB_T: '서브T',
};

export const DAYS = [
  { value: 'MON', label: '월' },
  { value: 'TUE', label: '화' },
  { value: 'WED', label: '수' },
  { value: 'THU', label: '목' },
  { value: 'FRI', label: '금' },
  { value: 'SAT', label: '토' },
  { value: 'SUN', label: '일' },
] as const;

export const EVENTS = [
  { value: '10K', label: '10K' },
  { value: 'HALF', label: '하프 마라톤' },
  { value: 'MARATHON', label: '풀 마라톤' },
] as const;

export function formatTime(seconds: number): { h: number; m: number; s: number } {
  return {
    h: Math.floor(seconds / 3600),
    m: Math.floor((seconds % 3600) / 60),
    s: seconds % 60,
  };
}

// 최근 기록 입력용 종목 (5K 포함 — 목표 종목 EVENTS와 별개)
export const RECORD_EVENTS = [
  { value: '5K', label: '5K' },
  { value: '10K', label: '10K' },
  { value: 'HALF', label: '하프 마라톤' },
  { value: 'MARATHON', label: '풀 마라톤' },
] as const;

export const TRAINING_STYLES = [
  {
    value: 'DANIELS',
    title: '다니엘스',
    description: '대회일 기준 18주 주기화 훈련. 인터벌·템포 등 다양한 훈련으로 단계적으로 강도를 올려요.',
  },
  {
    value: 'NSM',
    title: 'NSM (노르웨이 싱글)',
    description: '역치 바로 아래 강도의 서브T 반복 + 아주 편한 이지런. 몰아붙이지 않고 꾸준히 쌓는 요즘 대세 훈련법이에요.',
  },
] as const;

export const TRAINING_STYLE_LABELS: Record<string, string> = {
  DANIELS: '다니엘스',
  NSM: 'NSM',
};
