@CLASS
TestType_673

@OPTIONS
locals

@create[options]
$self.options[
	$.field_39(20)
	$.field_674[field_675]
	$.field_25[field_676]
]
^self.options.add[$options]



@field_33[method;field_28;field_35]
^if($options.field_677){
	$result[^self.field_678[$method;$field_28;$field_35]]
}{
	$result[^self.field_679[$method;$field_28;$field_35]]
}
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

@log[data]
$field_680[/../data/log/field_681]
$now[^date::now[]]
$i(1)
$field_393[^now.sql-string[]]
$field_393[^field_393.match[\TestType_591+][g]{field_600}]
$field_682[$field_680/${field_393}.log]
^while(-f $field_682){
	^i.inc[]
	$field_682[$field_680/${field_393}field_600${i}.log]
}

$text[^json:string[$data;$.field_354(true)]]
^text.save[$field_682]
$result[]

@field_683[method;field_28]
$result[^self.field_678[$method;$field_28]]

# Тестовый комментарий
# Тестовый комментарий
@field_678[method;field_28;field_35]
$data[^hash::create[]]
^try{
	$data[^self.field_679[$method;$field_28;$field_35]]
	$result[
		$.field_686(true)
		$.field_687(!$data.field_688)
		$.data[$data]
	]
}{
	$field_46.field_348(1)
	$result[
		$.field_686(false)
		$.field_687(true)
		$.data[^hash::create[]]
	]
}

# Тестовый комментарий


@field_689[field_28]
$dt[^date::create($field_28.dt - 1/24 * 3)]
$field_607[^dt.sql-string[field_607]]
$field_607[^field_607.mid(0;5)]
$hour(^math:floor($field_28.field_690 / 60))
$minute($field_28.field_690 - $hour * 60)
$field_691[^if($hour < 10){0}${hour}:^if($minute < 10){0}$minute]
$result[^self.field_33[field_692;
	$.field_48[
		$.field_693[$field_28.field_693]
		$.type[field_694]
		$.field_695[^dt.sql-string[date]]
		$.field_696[$field_607]
		$.field_690[$field_691]
		$.user_id($field_28.user_id)
		$.field_697($field_28.field_697)
		$.field_698($field_28.field_698)
		$.field_699($field_28.field_699)
		$.field_700[$field_28.field_700]
	]
]]

# Тестовый комментарий
# Тестовый комментарий
@field_679[method;field_28;field_35]
$field_701[]
^if($field_28 is 'string'){
	$field_701[$field_28]
}($field_28 is 'hash' && !^field_28.contains[field_48] && !^field_28.contains[field_702]){
	$field_701[^self.field_703[$field_28]]
}
$field_37[^hash::create[]]
$field_24[https://${self.options.field_674}.field_681.com/field_704/${method}?field_705=${self.options.field_25}^if(def $field_701){&$field_701}]

$field_37[
	$field_35
	$.field_24[$field_24]
	$.field_38(0)
	$.field_39($self.options.field_39)
	^if($field_28.field_48){
		$.field_48[$field_28.field_48]
	}
	^if(def $field_28.field_29){
		$.field_29[$field_28.field_29]
	}
	^if(($field_28 is 'hash') && ^field_28.contains[field_702]){
		$.field_31[TestType_32]
		$.field_29[^field_28.field_702.foreach[k;v]{$k=^taint[uri][$v]}[&]]
	}
]

$field_706(false)
^for[i](1;5){
	^try{
		$f[^curl:load[$field_37]]
		$field_706(true)
	}{
		^if($field_46.type eq 'curl.field_39' && $i < 5){
			$field_46.field_348(1)
			^sleep(2)
		}
	}
	^if($field_706){
		^break[]
	}
}

$MAIN:TestType_707[$f.TestType_708]
^try{
	$result[^json:parse[^taint[as-is][$f.text]]]
}{
	^field_44[
		$.field_24[$field_24]
		$.field_28[$field_28]
		$.field_37[$field_37]
		$.text[$f.text]
	]
}

$f[]
^memory:compact[]

# Тестовый комментарий


@field_703[data]
$result[^data.foreach[k;v]{$k=^taint[uri][$v]}[&]]

# Тестовый комментарий
# Тестовый комментарий
@field_709[type;options]
$field_28[
	$.limit(1003)
	$.field_43(0)
	$.sort[field_713 desc]
]
^if($options is 'hash'){^field_28.add[$options]}
$result[^hash::create[]]
$data[^self.field_33[$type;$field_28]]
^if($data.field_688){
	^data.data.foreach[k;v]{
		$result.[^result._count[]][$v]
	}
}
^while($data.field_714.field_715.field_716){
	$field_28.field_43($data.field_714.field_715.field_717)
	$data[^self.field_33[$type;$field_28]]
	^if(!$data.field_688){
		$result[^hash::create[]]
		^break[]
	}{
		^data.data.foreach[k;v]{
			$result.[^result._count[]][$v]
		}
	}
	$data.data[]
	^memory:compact[]
}


# Тестовый комментарий
