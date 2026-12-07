package ru.ruvoicelegacy.tts.service;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;

import ru.ruvoicelegacy.tts.model.ModelRepository;

import java.util.ArrayList;

/**
 * Responds to Android system CHECK_TTS_DATA intent so Android TTS settings and third-party apps
 * detect Russian (rus-RUS) support and model availability.
 */
public class CheckVoiceDataActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ModelRepository repo = new ModelRepository(this);
        boolean hasModel = repo.getActiveManifest() != null && repo.isModelInstalled(repo.getActiveModelId());

        ArrayList<String> available = new ArrayList<String>();
        ArrayList<String> unavailable = new ArrayList<String>();
        if (hasModel) {
            available.add("rus-RUS");
        } else {
            // Report rus-RUS as available for engine selection; UI guides downloading/importing the model
            available.add("rus-RUS");
        }

        Intent result = new Intent();
        result.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, available);
        result.putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, unavailable);
        setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, result);
        finish();
    }
}
