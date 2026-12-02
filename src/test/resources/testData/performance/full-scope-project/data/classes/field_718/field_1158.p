# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий


@CLASS
field_1158

@field_1161[text;values;options][s;t;field_808]
^if(!($values is hash)){$values[$form:tables]}
^if(!($options is hash)){$options[^hash::create[]]}
$result[$text]
$result[^result.match[(<input[^^>]*\field_1162\s*=\s*"(.*?)"[^^>]*?)(/?>)][g]{^if(^values.contains[$match.2]){^match.1.match[\field_1163\s*=\s*".*?"][]{} value="^if($values.[$match.2] is table || $values.[$match.2] is hash){$values.[$match.2].field}{$values.[$match.2]}" }{$match.1}$match.3}]
$result[^result.match[(<textarea[^^>]*\field_1162\s*=\s*"(.*?)"[^^>]*?)(/>|>.*?</textarea>)][g]{$match.1>^if(^values.contains[$match.2]){$values.[$match.2].field}</textarea>}]
$result[^result.match[(<select[^^>]*\field_1162\s*=\s*"(.*?)"[^^>]*?)(/>|>(.*?)</select>)][g]{$match.1>$field_808[^if(^values.contains[$match.2]){^if($values.[$match.2] is table){$values.[$match.2]}{^table::create{field^#0A$values.[$match.2]}}}{^table::create{field}}]^if(def $match.4){$s[$match.4]^s.match[<option([^^>]*?)(\field_1163\s*=\s*"(.*?)")?([^^>]*)>(.*?)(?=</?option>|^$)][g]{<option$match.1^if(def $match.3 || def $match.2){ value="$match.3"}^if(^field_808.locate[field;$match.3]){ field_1164="true"}{^if(^field_808.locate[field;$match.5]){ field_1164="true"}}$match.4>$match.5}}^if(^options.contains[$match.2]){$t[$options.[$match.2]]^t.menu{<option^if(def $t.1){ value="$t.1"}^if(^field_808.locate[field;$t.1]){ field_1164="true"}{^if(^field_808.locate[field;$t.0]){ field_1164="true"}}>$t.0</option>}}</select>}]
# Тестовый комментарий


@field_1165[text;field_1166;field_1167]
$result[$field_1167]
^if(def $text){
	^text.match[<select[^^>]*\field_1162\s*=\s*"$field_1166"[^^>/]*>(.+?)</select>][]{
		^match.1.match[<option[^^>]*\field_1163\s*=\s*"$field_1167"[^^>]*>(.+?)</option>][]{
			$result[$match.1]
		}
	}
}
# Тестовый комментарий


@field_1168[text;field_1169][name;t;value]
$result[]
^if(def $text && ^text.match[\s$field_1169\s*=\s*]){
	^text.match[<select\s[^^>]*name\s*=\s*"([^^"]+)"[^^>]*>\s*((?:<option[^^>]*>[^^>]*<\/option>\s*)*<option\s[^^>]*$field_1169\s*=\s*"[^^"]+".*?)<\/select>][g]{
		$name[$match.1]
		$t[$form:tables.$name]
		^if($t){
			^match.2.match[<option(\s[^^>]*)$field_1169\s*=\s*"([^^"]+)"([^^>]*)>(.*?)<\/option>][g]{
				$value[${match.1}$match.3]
				^if(def $value && ^value.match[\field_1163\s*=\s*"([^^"]*)"]){
					$value[^value.match[.*\field_1163\s*=\s*"([^^"]*)".*][]{$match.1}]
				}{
					$value[$match.4]
				}
				^if(^t.locate[field;$value]){
					$result[^if(def $result){$result,}$match.2]
				}
			}
		}
	}
}
# Тестовый комментарий
