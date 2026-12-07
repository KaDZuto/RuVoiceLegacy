package ru.ruvoicelegacy.tts.service;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;

import ru.ruvoicelegacy.tts.R;

/**
 * Responds to Android system GET_SAMPLE_TEXT intent with a Russian sample phrase.
 */
public class GetSampleTextActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent result = new Intent();
        result.putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT, getString(R.string.sample_text_ru));
        setResult(RESULT_OK, result);
        finish();
    }
}
