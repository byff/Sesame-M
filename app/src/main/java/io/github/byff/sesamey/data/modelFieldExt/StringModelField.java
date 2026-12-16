package io.github.byff.sesamey.data.modelFieldExt;


import android.content.Context;
import android.view.View;


import io.github.byff.sesamey.data.ModelField;

public class StringModelField extends ModelField<String> {

    public StringModelField(String code, String name, String value) {
        super(code, name, value);
    }

    @Override
    public String getType() {
        return "STRING";
    }

    @Override
    public String getConfigValue() {
        return value;
    }

    @Override
    public void setConfigValue(String configValue) {
        value = configValue;
    }

    @Override
    public View getView(Context context) {
        return null;
    }

}
