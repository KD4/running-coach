import { List, ListRow, Checkbox } from '@toss/tds-mobile';
import { adaptive } from '@toss/tds-colors';
import { TRAINING_STYLES } from '../../constants/workout';
import type { StepProps } from './types';

export default function StepTrainingStyle({ formData, updateFormData }: StepProps) {
  return (
    <List>
      {TRAINING_STYLES.map((style) => (
        <ListRow
          key={style.value}
          role="checkbox"
          aria-checked={formData.trainingStyle === style.value}
          onClick={() => updateFormData({ trainingStyle: style.value })}
          contents={
            <ListRow.Texts
              type="2RowTypeA"
              top={style.title}
              topProps={{ color: adaptive.grey800 }}
              bottom={style.description}
              bottomProps={{ color: adaptive.grey600 }}
            />
          }
          right={<Checkbox.Line size={24} checked={formData.trainingStyle === style.value} />}
          verticalPadding="large"
        />
      ))}
    </List>
  );
}
