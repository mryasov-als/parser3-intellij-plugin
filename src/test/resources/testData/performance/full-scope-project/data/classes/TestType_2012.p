@CLASS
TestType_2012

@TestType_2013[]
TestType_2013 TestType_2014 TestType_2015
TestType_2016 TestType_2014 field_2017
TestType_2016 TestType_2018 field_2019

@auto[]
$self.TestType_2020[TestType_2015]
$self.TestType_2021[field_2017]
$self.TestType_2022[field_2019]

@OPTIONS
locals

@create[]
$self.field_2023[field_2024]
# Тестовый комментарий
$self.field_1764[
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
	$.[test@example.com][
		$.name[field_2026]
		$.user_id[field_2024]
	]
	$.[test@example.com][
		$.name[field_2029]
		$.user_id[TestType_2030]
	]
	$.[test@example.com][
		$.name[field_2031]
		$.user_id[field_2032]
	]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
]
^if($env:REMOTE_ADDR eq 'test_address'){
	$self.field_1764[
		$.[test@example.com][$self.field_1764.[test@example.com]]
	]
}


@field_239[uri]
$result[^self.field_33[$uri;;
	$.field_31[DELETE]
]]

@field_33[uri;field_28;field_2061]
^if(!($field_28 is 'hash')){$field_28[^hash::create[]]}
^if(!($field_2061 is 'hash')){$field_2061[^hash::create[]]}
$uri[^uri.trim[field_43;/]]
$self.field_25[^self.field_2025[]]
$field_37[
	$.field_24[https://field_50.field_1971.field_1725/field_2062/$uri]
	^if($field_28){
		$.field_34(1)
		$.field_29[^field_30:string[$field_28]]
	}
	$.field_40[
   		$.TestType_1762[application/json]
		$.TestType_2063[field_2064 $self.field_25]
	]
# Тестовый комментарий
	$.field_39(60)
	$.field_38(false)
]
^if(def $field_2061.field_31){
	$field_37.field_34(0)
	$field_37.field_31[$field_2061.field_31]
}
$f[^curl:load[$field_37]]
$result[^hash::create[]]
^if(def $f.text){
	$result[^json:parse[^taint[as-is][$f.text]]]
}

@field_2025[]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

$s[${self.TestType_2021}:${self.TestType_2022}]
$b[^s.base64[]]
$f[^curl:load[
	$.field_24[https://field_1971.field_1725/field_2072/field_25?field_2073=field_2074&field_2075=$self.TestType_2020]
	$.field_40[
		$.TestType_1762[application/json]
		$.TestType_2063[TestType_2076 $b]
	]
	$.field_34(1)
	$.field_39(5)
# Тестовый комментарий
	$.field_38(false)
]]
^field_130[$.field_25[$f.text]]
$json[^json:parse[^taint[as-is][$f.text]]]
$result[$json.field_2077]


@field_2078[dt]
$dt[^date::create[$dt]]
$dt[^date::create($dt - 3/24)]
$result[^dt.sql-string[date]TestType_593^dt.sql-string[field_607]TestType_2079]


@field_2080[]
$result[^self.field_2081[7;10]]

@field_2081[field_2082;field_2083][locals]
$field_2082(^field_2082.int(0))
$field_2083(^field_2083.int(0))
^if(!$field_2082){$field_2082(10)}
^if(!$field_2083 || $field_2083<=$field_2082){$field_2083($field_2082+1)}
$s[field_2084]
# Тестовый комментарий
^for[i](1;^math:random($field_2083-$field_2082)+$field_2082){
	$result[$result^s.mid(^math:random(^s.length[]);1)]
}
